package com.homefolio.feeds

import java.util.Locale

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Transport is injected. The app layer supplies an HTTPS implementation
 * (e.g. OkHttp/HttpURLConnection); tests supply a fake. This module itself
 * never opens a socket, and tests never touch the network.
 */
fun interface Fetcher {
    fun fetch(url: String): FetchResponse
}

data class FetchResponse(
    val httpStatus: Int,
    val body: ByteArray,
    val retryAfterSeconds: Long? = null,
    /** Response Content-Type when the transport provides one (BSE soft-404 check). */
    val contentType: String? = null,
    /** Host that actually answered, after any redirects. The
     *  request log records it so "what left this phone" names
     *  the real recipient, not just the intended source. */
    val finalHost: String? = null,
) {
    val bodyText: String get() = body.toString(Charsets.UTF_8)
    override fun equals(other: Any?): Boolean =
        other is FetchResponse && httpStatus == other.httpStatus && body.contentEquals(other.body)
    override fun hashCode(): Int = 31 * httpStatus + body.contentHashCode()
}

/** A redirect tried to leave the source's own domain (or HTTPS):
 *  refused before any identifier in the URL could reach it. */
class RedirectBlockedException(val blockedHost: String?) :
    java.io.IOException(
        "Price feed redirect to an unexpected host was blocked",
    )

class ConsentRequiredException(val source: FeedSource) :
    IllegalStateException("No consent to contact ${source.displayName}; ask the user first")

class SourceDisabledException(val source: FeedSource) :
    IllegalStateException("${source.displayName} is toggled off by the user")

class FeedHttpException(
    val source: FeedSource,
    val httpStatus: Int,
    /** Server Retry-After, when sent; callers must not retry sooner. */
    val retryAfterSeconds: Long? = null,
    /**
     * True when a 200 HTML soft-404 was surfaced as a synthetic 404
     * (BSE). Walk-back treats it like a 404, but gap-fill must not
     * persist it as a no-data day: an ambiguous challenge/outage page
     * must never suppress future retries (Chavanni bse_bhavcopy.py
     * gap-fill HTML branch).
     */
    val softNotFound: Boolean = false,
) : IllegalStateException("${source.displayName} returned HTTP $httpStatus")

/**
 * A valid response with zero usable rows. Distinct from a parse
 * failure: gap-fill retries an empty bhavcopy a few runs before
 * recording the day as no-data (Chavanni empty-retry cap), while a
 * broken file is an error retried next run. Still an
 * [IllegalArgumentException] for existing callers/tests.
 */
class EmptyFeedException(val source: FeedSource, message: String) :
    IllegalArgumentException(message)

/** Endpoint construction. Only scheme codes / symbols ever enter a URL. */
object Endpoints {
    const val AMFI_NAV_ALL = "https://portal.amfiindia.com/spages/NAVAll.txt"

    fun mfApiHistory(schemeCode: String, from: LocalDate? = null, to: LocalDate? = null): String {
        SentIdentifier.SchemeCode(schemeCode) // validates digits-only
        val base = "https://api.mfapi.in/mf/$schemeCode"
        val params = listOfNotNull(
            from?.let { "startDate=$it" },
            to?.let { "endDate=$it" },
        )
        return if (params.isEmpty()) base else base + "?" + params.joinToString("&")
    }

    /** Latest NAV only; same payload shape, one-element data array.
     *  Verified live 25-Dec-2026. See docs/feeds-verification.md. */
    fun mfApiLatest(schemeCode: String): String {
        SentIdentifier.SchemeCode(schemeCode) // validates digits-only
        return "https://api.mfapi.in/mf/$schemeCode/latest"
    }

    /** UDiFF bhavcopy zip for a trading date, e.g. ..._20261224_F_0000.csv.zip */
    fun nseBhavcopyZip(date: LocalDate): String {
        val d = date.format(DateTimeFormatter.BASIC_ISO_DATE)
        return "https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_${d}_F_0000.csv.zip"
    }

    /**
     * Transliteration of Chavanni `historical_equity.py` YAHOO_CHART_URL
     * (lines 26-29): explicit period1/period2 epoch bounds, daily bars,
     * split events — never range=, which caps history silently.
     */
    fun yahooChart(symbol: String, period1: Long, period2: Long): String {
        SentIdentifier.Symbol(symbol) // validates plain symbol, rejects PAN-shaped input
        val enc = URLEncoder.encode(symbol, Charsets.UTF_8).replace("+", "%20")
        return "https://query1.finance.yahoo.com/v8/finance/chart/$enc" +
            "?period1=$period1&period2=$period2&interval=1d&events=split"
    }

    /** Yahoo needs an exchange suffix for Indian listings: RELIANCE -> RELIANCE.NS */
    fun yahooSymbol(nseSymbol: String): String =
        if (nseSymbol.contains('.')) nseSymbol else "$nseSymbol.NS"

    /**
     * Suffixes to try, in order (Chavanni historical_equity.py:954-975:
     * BSE listings ask .BO first, others .NS first, and a miss on the
     * first suffix falls back to the other). A symbol already carrying
     * a suffix is asked exactly as stored.
     */
    fun yahooSymbols(symbol: String, preferBse: Boolean = false): List<String> =
        if (symbol.contains('.')) {
            listOf(symbol)
        } else if (preferBse) {
            listOf("$symbol.BO", "$symbol.NS")
        } else {
            listOf("$symbol.NS", "$symbol.BO")
        }

    /** BSE UDiFF bhavcopy CSV for a trading date (plain CSV, not zipped). */
    fun bseBhavcopyCsv(date: LocalDate): String {
        val d = date.format(DateTimeFormatter.BASIC_ISO_DATE)
        return "https://www.bseindia.com/download/BhavCopy/Equity/" +
            "BhavCopy_BSE_CM_0_0_0_${d}_F_0000.CSV"
    }

    /** Protean CRA NPS NAV zip for a date: NAV_File_DDMMYYYY.zip */
    fun npsNavZip(date: LocalDate): String {
        val d = date.format(DateTimeFormatter.ofPattern("ddMMuuuu", Locale.ROOT))
        return "https://www.npscra.proteantech.in/download/NAV_File_$d.zip"
    }

    const val FUND_COSTS_CSV_GZ =
        "https://api.tigzig.com/mf/v1/download/scheme_details_latest.csv.gz"

    const val SBI_USD_CSV =
        "https://raw.githubusercontent.com/sahilgupta/sbi-fx-ratekeeper/main/" +
            "csv_files/SBI_REFERENCE_RATES_USD.csv"

    /** NSE PR zip for a date: PR<DDMMYY>.zip (corporate actions). */
    fun nsePrZip(date: LocalDate): String {
        val d = date.format(DateTimeFormatter.ofPattern("ddMMuu", Locale.ROOT))
        return "https://nsearchives.nseindia.com/archives/equities/bhavcopy/pr/PR$d.zip"
    }

    /** NSE index constituent CSV; [fileName] must be a known index list. */
    fun equityMetadataCsv(fileName: String): String {
        require(EquityMetadataFeed.INDEX_CAP_SOURCES.any { it.first == fileName }) {
            "Unknown index constituent file: $fileName"
        }
        return "https://nsearchives.nseindia.com/content/indices/$fileName"
    }

    /**
     * Chavanni `equity_metadata.py` NIFTY_INDICES_FALLBACK_BASE: the same
     * constituent file from niftyindices.com when the NSE archive fails.
     */
    fun equityMetadataFallbackCsv(fileName: String): String {
        require(EquityMetadataFeed.INDEX_CAP_SOURCES.any { it.first == fileName }) {
            "Unknown index constituent file: $fileName"
        }
        return "https://www.niftyindices.com/IndexConstituent/$fileName"
    }
}

/** One PR file's facts: structural rows + dividends + unreadable note. */
data class NseCorporateActionDay(
    val sourceFile: String,
    val structural: List<NseBcRow>,
    val dividends: List<DividendRow>,
    val dividendUnreadableNote: String?,
)

/**
 * The single gate every request passes through: consent check, per-source
 * toggle, rate-limit spacing, then fetch, then a "what left this phone" log
 * entry — including for blocked attempts, so the log is complete.
 * Retries/backoff timing are decided by [RateLimitPolicy]; sleeping is the
 * caller's job (this class never blocks a thread on a timer).
 */
class FeedGateway(
    private val fetcher: Fetcher,
    private val consent: () -> FeedConsent,
    private val log: RequestLog,
    private val rateLimit: RateLimitPolicy = RateLimitPolicy(),
    private val clock: () -> Instant = Instant::now,
) {
    // Keyed by source+host: the equity-metadata niftyindices fallback is a
    // different host and must not be rate-limited by the NSE attempt
    // that just failed (Chavanni tries the next base at once).
    private val lastRequestAt = HashMap<String, Instant>()

    fun fetch(
        source: FeedSource,
        purpose: RequestPurpose,
        url: String,
        identifiersSent: List<SentIdentifier>,
    ): FetchResponse {
        validateRequest(source, url, identifiersSent)
        val now = clock()
        val c = consent()
        if (c.state != ConsentState.GRANTED) {
            log.record(RequestLogEntry(now, source, purpose, identifiersSent, 0, RequestOutcome.BLOCKED_NO_CONSENT))
            throw ConsentRequiredException(source)
        }
        if (!c.isEnabled(source)) {
            log.record(RequestLogEntry(now, source, purpose, identifiersSent, 0, RequestOutcome.BLOCKED_SOURCE_DISABLED))
            throw SourceDisabledException(source)
        }
        val rateKey = source.name + "@" +
            (runCatching { URI(url).host }.getOrNull() ?: source.host)
        if (!rateLimit.mayRequestNow(lastRequestAt[rateKey], now)) {
            log.record(RequestLogEntry(now, source, purpose, identifiersSent, 0, RequestOutcome.RATE_LIMITED))
            throw IllegalStateException(
                "Rate limit: next ${source.displayName} request not before ${rateLimit.earliestNext(lastRequestAt[rateKey])}",
            )
        }
        lastRequestAt[rateKey] = now
        val response = try {
            fetcher.fetch(url)
        } catch (e: RedirectBlockedException) {
            log.record(
                RequestLogEntry(
                    now, source, purpose, identifiersSent, 0,
                    RequestOutcome.NETWORK_ERROR,
                    finalHost = e.blockedHost,
                ),
            )
            throw e
        } catch (e: Exception) {
            log.record(RequestLogEntry(now, source, purpose, identifiersSent, 0, RequestOutcome.NETWORK_ERROR))
            throw e
        }
        val ok = response.httpStatus in 200..299
        log.record(
            RequestLogEntry(
                timestamp = now,
                source = source,
                purpose = purpose,
                identifiersSent = identifiersSent,
                responseBytes = response.body.size.toLong(),
                outcome = if (ok) RequestOutcome.SUCCESS else RequestOutcome.HTTP_ERROR,
                httpStatus = response.httpStatus,
                finalHost = response.finalHost,
            ),
        )
        if (!ok) {
            throw FeedHttpException(source, response.httpStatus, response.retryAfterSeconds)
        }
        return response
    }

    /**
     * The URL, the toggled source and the logged identifiers must agree.
     * Without this, a caller could fetch a per-holding mfapi/Yahoo URL
     * under a bulk source (bypassing its toggle) or log
     * "nothing sent" for a request that carried a symbol — the request
     * log would be false. A mismatch is a programmer error: nothing is
     * fetched and nothing is logged, because nothing left the phone.
     */
    private fun validateRequest(
        source: FeedSource,
        url: String,
        identifiersSent: List<SentIdentifier>,
    ) {
        val uri = runCatching { URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("Unparseable feed URL for ${source.displayName}")
        // EQUITY_METADATA has exactly one disclosed second host: the
        // niftyindices fallback (Chavanni equity_metadata.py). Every
        // other source is pinned to its one host.
        val hostOk = uri.host == source.host ||
            (source == FeedSource.EQUITY_METADATA &&
                uri.host == "www.niftyindices.com")
        require(uri.scheme == "https" && hostOk) {
            "URL host ${uri.host} does not match ${source.displayName} (${source.host})"
        }
        val path = uri.rawPath ?: ""
        fun requireBulk() = require(
            identifiersSent == listOf(SentIdentifier.NoneBulk),
        ) { "${source.displayName} is a bulk file; identifiers must be NoneBulk" }
        fun requireScheme(codeInPath: String?) {
            val logged = identifiersSent.singleOrNull() as? SentIdentifier.SchemeCode
            require(logged != null && logged.code == codeInPath) {
                "Logged scheme code does not match the ${source.displayName} URL"
            }
        }
        when (source) {
            FeedSource.AMFI_NAV -> {
                require(path == "/spages/NAVAll.txt") { "Unexpected AMFI path: $path" }
                requireBulk()
            }
            FeedSource.NSE_BHAVCOPY -> {
                require(
                    path.startsWith("/content/cm/BhavCopy_NSE_CM_") &&
                        path.endsWith(".csv.zip"),
                ) { "Unexpected NSE bhavcopy path: $path" }
                requireBulk()
            }
            FeedSource.MFAPI_HISTORY -> requireScheme(
                Regex("""/mf/(\d+)(/latest)?""").matchEntire(path)?.groupValues?.get(1),
            )
            FeedSource.BENCHMARK_NIFTY50 -> {
                // Default-on only because the code is a fixed public
                // constant; any other scheme here would be a per-holding
                // lookup smuggled past the mfapi toggle.
                requireScheme(
                    Regex("""/mf/(\d+)""").matchEntire(path)?.groupValues?.get(1),
                )
                require(
                    (identifiersSent.single() as SentIdentifier.SchemeCode).code ==
                        NiftyBenchmark.SCHEME_CODE,
                ) { "Benchmark source may only fetch the fixed proxy scheme" }
            }
            FeedSource.YAHOO_CHART -> {
                val segment = Regex("""/v8/finance/chart/(.+)""")
                    .matchEntire(path)?.groupValues?.get(1)
                val symbolInPath = segment?.let {
                    runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull()
                }
                val logged = identifiersSent.singleOrNull() as? SentIdentifier.Symbol
                require(logged != null && logged.symbol == symbolInPath) {
                    "Logged symbol does not match the Yahoo URL"
                }
            }
            FeedSource.BSE_BHAVCOPY -> {
                require(
                    Regex("""/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_\d{8}_F_0000\.CSV""")
                        .matches(path),
                ) { "Unexpected BSE bhavcopy path: $path" }
                requireBulk()
            }
            FeedSource.NPS_NAV -> {
                require(Regex("""/download/NAV_File_\d{8}\.zip""").matches(path)) {
                    "Unexpected NPS NAV path: $path"
                }
                requireBulk()
            }
            FeedSource.EQUITY_METADATA -> {
                val fileName = when {
                    path.startsWith("/content/indices/") ->
                        path.removePrefix("/content/indices/")
                    path.startsWith("/IndexConstituent/") ->
                        path.removePrefix("/IndexConstituent/")
                    else -> ""
                }
                require(
                    EquityMetadataFeed.INDEX_CAP_SOURCES.any { it.first == fileName },
                ) { "Unexpected equity metadata path: $path" }
                requireBulk()
            }
            FeedSource.HISTORICAL_MF_BULK, FeedSource.MF_PORTFOLIO_BULK -> {
                // Bulk archives stream through the app-layer transport
                // (hundreds of MB, never a whole-body Fetcher response).
                // The gateway only ever sees the small release check.
                require(
                    path == "/repos/captn3m0/historical-mf-data/releases/latest" ||
                        path == "/repos/captn3m0/india-mutual-funds-info/releases/latest",
                ) { "Unexpected bulk release path: $path" }
                requireBulk()
            }
            FeedSource.FUND_COSTS -> {
                require(path == "/mf/v1/download/scheme_details_latest.csv.gz") {
                    "Unexpected fund costs path: $path"
                }
                requireBulk()
            }
            FeedSource.SBI_FX -> {
                require(
                    path == "/sahilgupta/sbi-fx-ratekeeper/main/" +
                        "csv_files/SBI_REFERENCE_RATES_USD.csv",
                ) { "Unexpected SBI FX path: $path" }
                requireBulk()
            }
            FeedSource.NSE_CORPORATE_ACTIONS -> {
                require(
                    Regex(
                        """/archives/equities/bhavcopy/pr/PR\d{6}\.zip""",
                    ).matches(path),
                ) { "Unexpected NSE PR path: $path" }
                requireBulk()
            }
        }
    }

    // Typed conveniences -----------------------------------------------------

    fun latestNavs(): ParseResult<AmfiNav> {
        val r = fetch(
            FeedSource.AMFI_NAV, RequestPurpose.LATEST_NAV_BULK,
            Endpoints.AMFI_NAV_ALL, listOf(SentIdentifier.NoneBulk),
        )
        val parsed = AmfiNavParser.parse(r.bodyText)
        // Chavanni amfi.py:254-257: zero usable rows is a source
        // failure (maintenance page), never a successful sync.
        if (parsed.items.isEmpty()) {
            throw EmptyFeedException(
                FeedSource.AMFI_NAV,
                "The AMFI NAV file has no usable rows; the source may be showing a maintenance page.",
            )
        }
        return parsed
    }

    fun navHistory(schemeCode: String, from: LocalDate? = null, to: LocalDate? = null): MfApiHistory {
        val r = fetch(
            FeedSource.MFAPI_HISTORY, RequestPurpose.NAV_HISTORY,
            Endpoints.mfApiHistory(schemeCode, from, to),
            listOf(SentIdentifier.SchemeCode(schemeCode)),
        )
        return MfApiParser.parse(r.bodyText).also {
            requireScheme(it, schemeCode)
            if (it.navs.isEmpty()) {
                throw EmptyFeedException(
                    FeedSource.MFAPI_HISTORY,
                    "mfapi returned no NAV rows for scheme $schemeCode",
                )
            }
        }
    }

    fun latestNav(schemeCode: String): MfApiHistory {
        val r = fetch(
            FeedSource.MFAPI_HISTORY, RequestPurpose.NAV_HISTORY,
            Endpoints.mfApiLatest(schemeCode),
            listOf(SentIdentifier.SchemeCode(schemeCode)),
        )
        return MfApiParser.parse(r.bodyText).also {
            requireScheme(it, schemeCode)
            if (it.navs.isEmpty()) {
                throw EmptyFeedException(
                    FeedSource.MFAPI_HISTORY,
                    "mfapi returned no NAV rows for scheme $schemeCode",
                )
            }
        }
    }

    /** A redirected/reused code upstream must never price the wrong fund. */
    private fun requireScheme(history: MfApiHistory, schemeCode: String) {
        require(history.schemeCode == schemeCode) {
            "mfapi scheme mismatch: asked $schemeCode, got ${history.schemeCode}"
        }
    }

    fun equityCloses(date: LocalDate): ParseResult<BhavcopyRow> {
        val r = fetch(
            FeedSource.NSE_BHAVCOPY, RequestPurpose.EQUITY_CLOSE_BULK,
            Endpoints.nseBhavcopyZip(date), listOf(SentIdentifier.NoneBulk),
        )
        val parsed = NseBhavcopyParser.parseZip(r.body)
        // Chavanni nse_bhavcopy.py:429-432: an empty file is refused as
        // a price sync, not recorded as success.
        if (parsed.items.isEmpty()) {
            throw EmptyFeedException(
                FeedSource.NSE_BHAVCOPY,
                "The NSE Bhavcopy file has no usable rows; refusing to record it as a price sync.",
            )
        }
        return parsed
    }

    /**
     * Nifty 50 benchmark proxy NAV history (see Benchmark.kt for the
     * source choice). [from] bounds the payload: incremental refresh
     * passes a recent date, a cold cache ~10 years back. The returned
     * scheme is validated against the fixed code and name, so a
     * reused/changed code upstream fails honestly instead of silently
     * benchmarking against the wrong fund.
     */
    fun benchmarkHistory(from: LocalDate? = null): MfApiHistory {
        val history = fetch(
            FeedSource.BENCHMARK_NIFTY50,
            RequestPurpose.BENCHMARK_HISTORY,
            Endpoints.mfApiHistory(NiftyBenchmark.SCHEME_CODE, from = from),
            listOf(SentIdentifier.SchemeCode(NiftyBenchmark.SCHEME_CODE)),
        ).let { MfApiParser.parse(it.bodyText) }
        require(history.schemeCode == NiftyBenchmark.SCHEME_CODE) {
            "Benchmark proxy scheme mismatch: got ${history.schemeCode}"
        }
        require(history.schemeName.contains("Nifty 50", ignoreCase = true)) {
            "Benchmark proxy name mismatch: ${history.schemeName}"
        }
        if (history.navs.isEmpty()) {
            throw EmptyFeedException(
                FeedSource.BENCHMARK_NIFTY50,
                "Benchmark proxy returned no NAV history",
            )
        }
        return history
    }

    /**
     * Yahoo closes between [from] and [toExclusive] (epoch bounds are
     * UTC midnights, Chavanni historical_equity.py:894/952). Defaults:
     * last month ending tomorrow IST, for a latest-price fallback; the
     * caller passes a wide [from] on an instrument's first price so the
     * full history is stored in one request.
     */
    fun yahooFallback(
        nseSymbol: String,
        from: LocalDate = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).minusMonths(1),
        toExclusive: LocalDate = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(1),
        preferBse: Boolean = false,
    ): YahooChart {
        val period1 = from.atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond()
        val period2 = toExclusive.atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond()
        var lastFailure: Exception? = null
        // .NS miss falls back to .BO (and vice versa for BSE-provenance
        // symbols): a BSE-only listing must not die on the .NS ask, and
        // a symbol backfilled from the BSE file must not be poisoned
        // into a wrong .NS identity. HTTP 429 stops at once — the
        // other suffix is the same host that asked us to slow down.
        for (symbol in Endpoints.yahooSymbols(nseSymbol, preferBse)) {
            try {
                val r = fetch(
                    FeedSource.YAHOO_CHART, RequestPurpose.EQUITY_PRICE_FALLBACK,
                    Endpoints.yahooChart(symbol, period1, period2),
                    listOf(SentIdentifier.Symbol(symbol)),
                )
                val chart = YahooChartParser.parse(r.bodyText)
                // Never price a holding from a different symbol's chart, and never
                // book a non-INR close as rupees for an Indian listing.
                require(chart.symbol.equals(symbol, ignoreCase = true)) {
                    "Yahoo symbol mismatch: asked $symbol, got ${chart.symbol}"
                }
                require(chart.currency == null || chart.currency == "INR") {
                    "Yahoo currency mismatch for $symbol: ${chart.currency}"
                }
                if (chart.closes.isEmpty()) {
                    throw EmptyFeedException(
                        FeedSource.YAHOO_CHART,
                        "Yahoo returned no closes for $symbol",
                    )
                }
                return chart
            } catch (e: FeedHttpException) {
                if (e.httpStatus == 429) throw e
                lastFailure = e
            } catch (e: ConsentRequiredException) {
                throw e
            } catch (e: SourceDisabledException) {
                throw e
            } catch (e: Exception) {
                // Chart error / empty / mismatch / network: try the
                // other exchange suffix before giving up (oracle).
                lastFailure = e
            }
        }
        throw lastFailure
            ?: EmptyFeedException(
                FeedSource.YAHOO_CHART,
                "Yahoo returned no closes for $nseSymbol",
            )
    }

    /** BSE bulk closes for [date]; [today] rejects future-dated rows. */
    fun bseEquityCloses(date: LocalDate, today: LocalDate): ParseResult<BseBhavcopyRow> {
        val r = fetch(
            FeedSource.BSE_BHAVCOPY, RequestPurpose.EQUITY_CLOSE_BULK,
            Endpoints.bseBhavcopyCsv(date), listOf(SentIdentifier.NoneBulk),
        )
        // Chavanni bse_bhavcopy.py:519-523: a 200 HTML SPA page means
        // "not published / market closed" — surface it as a 404 so the
        // caller's walk-back tries the previous weekday instead of
        // dying in the CSV parser. The request log still shows the
        // real 200 that left the phone.
        if (isBseHtmlResponse(r.contentType, r.body)) {
            throw FeedHttpException(
                FeedSource.BSE_BHAVCOPY, 404, softNotFound = true,
            )
        }
        val parsed = BseBhavcopyParser.parseCsv(r.bodyText, today)
        // Chavanni bse_bhavcopy.py:525-526: zero usable rows = failure.
        if (parsed.items.isEmpty()) {
            throw EmptyFeedException(
                FeedSource.BSE_BHAVCOPY,
                "BSE bhavcopy for $date has no usable rows.",
            )
        }
        return parsed
    }

    /**
     * NPS bulk NAVs for [date]. The strict parser refuses the whole file
     * on any bad row, and the rows' date must match the requested file.
     */
    fun npsNavs(date: LocalDate, today: LocalDate): List<NpsNavRow> {
        val r = fetch(
            FeedSource.NPS_NAV, RequestPurpose.NPS_NAV_BULK,
            Endpoints.npsNavZip(date), listOf(SentIdentifier.NoneBulk),
        )
        val rows = NpsNavParser.parseZip(r.body, expectedDate = date, today = today)
        if (rows.isEmpty()) {
            throw EmptyFeedException(FeedSource.NPS_NAV, "NPS NAV file has no rows.")
        }
        return rows
    }

    /**
     * Fund expense ratios + exit-load terms (bulk .csv.gz). Caller
     * must run [FundCosts.validateReplacement] against saved counts
     * before replacing anything; a damaged file throws here.
     */
    fun fundCosts(today: LocalDate): List<FundCostRow> {
        val r = fetch(
            FeedSource.FUND_COSTS, RequestPurpose.FUND_COSTS_BULK,
            Endpoints.FUND_COSTS_CSV_GZ, listOf(SentIdentifier.NoneBulk),
        )
        require(r.body.size <= FundCosts.MAX_DOWNLOAD_BYTES) {
            "Expense ratio file is over " +
                "${FundCosts.MAX_DOWNLOAD_BYTES / (1024 * 1024)} MB; " +
                "kept saved expense ratios."
        }
        return FundCosts.parseGzip(r.body, today)
    }

    /**
     * SBI USD TT buying rates (bulk CSV). Caller must run
     * [FxRates.validateArchiveReplacement] before replacing saved
     * rates; future-dated rows refuse the file (oracle max_date).
     */
    fun sbiFxRates(
        today: LocalDate,
    ): Map<LocalDate, Pair<java.math.BigDecimal, String?>> {
        val r = fetch(
            FeedSource.SBI_FX, RequestPurpose.FX_RATES_BULK,
            Endpoints.SBI_USD_CSV, listOf(SentIdentifier.NoneBulk),
        )
        require(r.body.size <= FxRates.MAX_DOWNLOAD_BYTES) {
            "SBI exchange-rate file exceeds " +
                "${FxRates.MAX_DOWNLOAD_BYTES / (1024 * 1024)} MB limit; " +
                "kept saved rates."
        }
        val text = try {
            decodeUtf8Strict(r.body)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(
                "SBI exchange-rate file is not valid UTF-8; kept saved rates.", e,
            )
        }
        return try {
            FxRates.parseSbiUsdCsv(text, maxDate = today)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(
                "Downloaded SBI exchange-rate file is damaged (${e.message}); " +
                    "kept saved rates.",
                e,
            )
        }
    }

    /**
     * One day's NSE corporate-action facts + dividend announcements
     * from the PR zip. Facts only: storing/proposing is the app
     * layer's job once feed tables exist.
     */
    fun nseCorporateActions(date: LocalDate): NseCorporateActionDay {
        val r = fetch(
            FeedSource.NSE_CORPORATE_ACTIONS,
            RequestPurpose.CORPORATE_ACTIONS_BULK,
            Endpoints.nsePrZip(date), listOf(SentIdentifier.NoneBulk),
        )
        val (fileName, csvText) = CorporateActionsFeed.extractBcCsvFromPrZip(r.body)
        val structural = CorporateActionsFeed.parseNseBcCsv(csvText, date)
        val (dividends, unreadable) = CorporateActionsFeed.parseNseDividends(csvText)
        return NseCorporateActionDay(fileName, structural, dividends, unreadable)
    }

    /**
     * One index constituent list (sector / market-cap metadata), with the
     * Chavanni `equity_metadata.py` `sync_equity_metadata` fallback order:
     * NSE archive first, then niftyindices.com, per file. A response only
     * counts when it is HTTP 200 and "ISIN" appears in its first 300
     * characters (oracle check, verbatim) — an HTML challenge page from
     * either host falls through to the next base, never into the parser
     * as a successful empty list. Consent/toggle blocks are NOT fallback
     * triggers: they throw at once, so a switched-off source makes zero
     * requests to either host.
     */
    fun equityMetadata(fileName: String): List<IndexConstituent> {
        var lastFailure: Exception? = null
        for (url in listOf(
            Endpoints.equityMetadataCsv(fileName),
            Endpoints.equityMetadataFallbackCsv(fileName),
        )) {
            val response = try {
                fetch(
                    FeedSource.EQUITY_METADATA,
                    RequestPurpose.EQUITY_METADATA_BULK,
                    url, listOf(SentIdentifier.NoneBulk),
                )
            } catch (e: ConsentRequiredException) {
                throw e
            } catch (e: SourceDisabledException) {
                throw e
            } catch (e: Exception) {
                // Oracle: last_failure = HTTP status / exception name,
                // then the next base is tried.
                lastFailure = e
                continue
            }
            if ("ISIN" !in response.bodyText.take(300).uppercase(Locale.ROOT)) {
                lastFailure = EmptyFeedException(
                    FeedSource.EQUITY_METADATA,
                    "Index constituent file $fileName from " +
                        "${response.finalHost ?: "unknown host"} is not a CSV",
                )
                continue
            }
            val rows = EquityMetadataFeed.parseIndexCsv(response.bodyText)
            if (rows.isEmpty()) {
                lastFailure = EmptyFeedException(
                    FeedSource.EQUITY_METADATA,
                    "Index constituent file $fileName parsed to no rows",
                )
                continue
            }
            return rows
        }
        throw lastFailure ?: EmptyFeedException(
            FeedSource.EQUITY_METADATA,
            "Index constituent file $fileName could not be read",
        )
    }
}
