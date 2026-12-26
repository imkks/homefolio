package com.homefolio.feeds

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
) {
    val bodyText: String get() = body.toString(Charsets.UTF_8)
    override fun equals(other: Any?): Boolean =
        other is FetchResponse && httpStatus == other.httpStatus && body.contentEquals(other.body)
    override fun hashCode(): Int = 31 * httpStatus + body.contentHashCode()
}

class ConsentRequiredException(val source: FeedSource) :
    IllegalStateException("No consent to contact ${source.displayName}; ask the user first")

class SourceDisabledException(val source: FeedSource) :
    IllegalStateException("${source.displayName} is toggled off by the user")

class FeedHttpException(val source: FeedSource, val httpStatus: Int) :
    IllegalStateException("${source.displayName} returned HTTP $httpStatus")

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

    fun yahooChart(symbol: String, range: String = "1mo", interval: String = "1d"): String {
        SentIdentifier.Symbol(symbol) // validates plain symbol, rejects PAN-shaped input
        val enc = URLEncoder.encode(symbol, Charsets.UTF_8).replace("+", "%20")
        return "https://query1.finance.yahoo.com/v8/finance/chart/$enc?range=$range&interval=$interval"
    }

    /** Yahoo needs an exchange suffix for Indian listings: RELIANCE -> RELIANCE.NS */
    fun yahooSymbol(nseSymbol: String): String =
        if (nseSymbol.contains('.')) nseSymbol else "$nseSymbol.NS"
}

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
    private val lastRequestAt = HashMap<FeedSource, Instant>()

    fun fetch(
        source: FeedSource,
        purpose: RequestPurpose,
        url: String,
        identifiersSent: List<SentIdentifier>,
    ): FetchResponse {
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
        if (!rateLimit.mayRequestNow(lastRequestAt[source], now)) {
            log.record(RequestLogEntry(now, source, purpose, identifiersSent, 0, RequestOutcome.RATE_LIMITED))
            throw IllegalStateException(
                "Rate limit: next ${source.displayName} request not before ${rateLimit.earliestNext(lastRequestAt[source])}",
            )
        }
        lastRequestAt[source] = now
        val response = try {
            fetcher.fetch(url)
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
            ),
        )
        if (!ok) throw FeedHttpException(source, response.httpStatus)
        return response
    }

    // Typed conveniences -----------------------------------------------------

    fun latestNavs(): ParseResult<AmfiNav> {
        val r = fetch(
            FeedSource.AMFI_NAV, RequestPurpose.LATEST_NAV_BULK,
            Endpoints.AMFI_NAV_ALL, listOf(SentIdentifier.NoneBulk),
        )
        return AmfiNavParser.parse(r.bodyText)
    }

    fun navHistory(schemeCode: String, from: LocalDate? = null, to: LocalDate? = null): MfApiHistory {
        val r = fetch(
            FeedSource.MFAPI_HISTORY, RequestPurpose.NAV_HISTORY,
            Endpoints.mfApiHistory(schemeCode, from, to),
            listOf(SentIdentifier.SchemeCode(schemeCode)),
        )
        return MfApiParser.parse(r.bodyText)
    }

    fun latestNav(schemeCode: String): MfApiHistory {
        val r = fetch(
            FeedSource.MFAPI_HISTORY, RequestPurpose.NAV_HISTORY,
            Endpoints.mfApiLatest(schemeCode),
            listOf(SentIdentifier.SchemeCode(schemeCode)),
        )
        return MfApiParser.parse(r.bodyText)
    }

    fun equityCloses(date: LocalDate): ParseResult<BhavcopyRow> {
        val r = fetch(
            FeedSource.NSE_BHAVCOPY, RequestPurpose.EQUITY_CLOSE_BULK,
            Endpoints.nseBhavcopyZip(date), listOf(SentIdentifier.NoneBulk),
        )
        return NseBhavcopyParser.parseZip(r.body)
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
        require(history.navs.isNotEmpty()) { "Benchmark proxy returned no NAV history" }
        return history
    }

    fun yahooFallback(nseSymbol: String): YahooChart {
        val symbol = Endpoints.yahooSymbol(nseSymbol)
        val r = fetch(
            FeedSource.YAHOO_CHART, RequestPurpose.EQUITY_PRICE_FALLBACK,
            Endpoints.yahooChart(symbol), listOf(SentIdentifier.Symbol(symbol)),
        )
        return YahooChartParser.parse(r.bodyText)
    }
}
