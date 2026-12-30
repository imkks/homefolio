package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Injected fake fetcher: no live network in tests, ever. */
private class FakeFetcher(vararg responses: FetchResponse) : Fetcher {
    private val queue = ArrayDeque(responses.toList())
    val requestedUrls = mutableListOf<String>()
    override fun fetch(url: String): FetchResponse {
        requestedUrls += url
        return queue.removeFirst()
    }
}

class GatewayTest {
    private val now: Instant = Instant.parse("2026-12-25T10:00:00Z")
    private fun ok(body: String) = FetchResponse(200, body.toByteArray())

    @Test
    fun `blocked before consent, fetcher never called, attempt still logged`() {
        val fetcher = FakeFetcher(ok("should not be read"))
        val log = RequestLog()
        val gateway = FeedGateway(fetcher, { FeedConsent() }, log, clock = { now })
        assertThrows<ConsentRequiredException> { gateway.latestNavs() }
        assertTrue(fetcher.requestedUrls.isEmpty())
        assertEquals(RequestOutcome.BLOCKED_NO_CONSENT, log.all().single().outcome)
    }

    @Test
    fun `disabled source blocked after consent`() {
        val fetcher = FakeFetcher(ok("{}"))
        val log = RequestLog()
        // Yahoo on by default under the grant; switched off explicitly.
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.YAHOO_CHART, false)
        val gateway = FeedGateway(fetcher, { consent }, log, clock = { now })
        assertThrows<SourceDisabledException> { gateway.yahooFallback("RELIANCE") }
        assertTrue(fetcher.requestedUrls.isEmpty())
        assertEquals(RequestOutcome.BLOCKED_SOURCE_DISABLED, log.all().single().outcome)
    }

    @Test
    fun `mfapi history sends only the scheme code and logs bytes`() {
        val body = checkNotNull(javaClass.getResource("/fixtures/mfapi-history.json")).readText()
        val fetcher = FakeFetcher(ok(body))
        val log = RequestLog()
        val consent = FeedConsent().grant(now)
        val gateway = FeedGateway(fetcher, { consent }, log, clock = { now })
        val history = gateway.navHistory("125497", LocalDate.of(2023, 1, 1), LocalDate.of(2023, 12, 31))
        assertEquals("125497", history.schemeCode)
        assertEquals(
            "https://api.mfapi.in/mf/125497?startDate=2023-01-01&endDate=2023-12-31",
            fetcher.requestedUrls.single(),
        )
        val entry = log.all().single()
        assertEquals(listOf(SentIdentifier.SchemeCode("125497")), entry.identifiersSent)
        assertEquals(body.toByteArray().size.toLong(), entry.responseBytes)
        assertEquals(RequestOutcome.SUCCESS, entry.outcome)
    }

    @Test
    fun `http error is logged and thrown`() {
        val fetcher = FakeFetcher(FetchResponse(429, "slow down".toByteArray(), retryAfterSeconds = 60))
        val log = RequestLog()
        val gateway = FeedGateway(fetcher, { FeedConsent().grant(now) }, log, clock = { now })
        val e = assertThrows<FeedHttpException> { gateway.latestNavs() }
        assertEquals(429, e.httpStatus)
        assertEquals(RequestOutcome.HTTP_ERROR, log.all().single().outcome)
    }

    @Test
    fun `endpoint builders reject pan-shaped input and build expected urls`() {
        assertThrows<IllegalArgumentException> {
            Endpoints.yahooChart("ABCDE1234F", 0, 1)
        }
        assertThrows<IllegalArgumentException> { Endpoints.mfApiHistory("ABCDE1234F") }
        assertEquals(
            "https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv.zip",
            Endpoints.nseBhavcopyZip(LocalDate.of(2026, 12, 24)),
        )
        assertEquals("RELIANCE.NS", Endpoints.yahooSymbol("RELIANCE"))
        // Chavanni historical_equity.py URL: period1/period2 + split events.
        assertEquals(
            "https://query1.finance.yahoo.com/v8/finance/chart/RELIANCE.NS" +
                "?period1=100&period2=200&interval=1d&events=split",
            Endpoints.yahooChart("RELIANCE.NS", 100, 200),
        )
    }

    @Test
    fun `url source and logged identifiers must agree, no toggle bypass`() {
        val fetcher = FakeFetcher(ok("{}"))
        val log = RequestLog()
        val consent = FeedConsent().grant(now)
        val gateway = FeedGateway(fetcher, { consent }, log, clock = { now })
        // Per-holding mfapi URL smuggled under default-on bulk source.
        assertThrows<IllegalArgumentException> {
            gateway.fetch(
                FeedSource.AMFI_NAV, RequestPurpose.LATEST_NAV_BULK,
                "https://api.mfapi.in/mf/135762/latest",
                listOf(SentIdentifier.NoneBulk),
            )
        }
        // Benchmark source (default-on) may only fetch the fixed proxy code.
        assertThrows<IllegalArgumentException> {
            gateway.fetch(
                FeedSource.BENCHMARK_NIFTY50, RequestPurpose.BENCHMARK_HISTORY,
                "https://api.mfapi.in/mf/135762",
                listOf(SentIdentifier.SchemeCode("135762")),
            )
        }
        // Log must not claim "nothing sent" for a symbol-bearing URL.
        val yahooOn = FeedGateway(
            fetcher, { consent.withToggle(FeedSource.YAHOO_CHART, true) }, log,
            clock = { now },
        )
        assertThrows<IllegalArgumentException> {
            yahooOn.fetch(
                FeedSource.YAHOO_CHART, RequestPurpose.EQUITY_PRICE_FALLBACK,
                Endpoints.yahooChart("RELIANCE.NS", 100, 200),
                listOf(SentIdentifier.NoneBulk),
            )
        }
        assertTrue(fetcher.requestedUrls.isEmpty())
    }

    @Test
    fun `mfapi and yahoo responses for a different instrument are rejected`() {
        val mfapiBody = """{"meta":{"scheme_code":999999,"scheme_name":"Other"},
            "data":[{"date":"24-12-2026","nav":"10.0"}],"status":"SUCCESS"}"""
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.MFAPI_HISTORY, true)
            .withToggle(FeedSource.YAHOO_CHART, true)
        val mfGateway = FeedGateway(
            FakeFetcher(ok(mfapiBody)), { consent }, RequestLog(), clock = { now },
        )
        assertThrows<IllegalArgumentException> { mfGateway.latestNav("135762") }

        val yahooBody = """{"chart":{"result":[{"meta":{"symbol":"TCS.NS",
            "currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},
            "timestamp":[1798070400],"indicators":{"quote":[{"close":[100.0]}]}}],
            "error":null}}"""
        // .NS mismatch falls back to .BO (fix round 2); both
        // suffixes returning another symbol's chart is rejected.
        val yFetcher = FakeFetcher(ok(yahooBody), ok(yahooBody))
        val yGateway = FeedGateway(
            yFetcher, { consent }, RequestLog(),
            rateLimit = RateLimitPolicy(
                minIntervalPerSource = java.time.Duration.ZERO,
            ),
            clock = { now },
        )
        assertThrows<IllegalArgumentException> { yGateway.yahooFallback("RELIANCE") }
        assertEquals(2, yFetcher.requestedUrls.size)
        assertTrue(yFetcher.requestedUrls[0].contains("RELIANCE.NS"))
        assertTrue(yFetcher.requestedUrls[1].contains("RELIANCE.BO"))
    }

    @Test
    fun `http exception carries retry-after`() {
        val gateway = FeedGateway(
            FakeFetcher(FetchResponse(429, ByteArray(0), retryAfterSeconds = 120)),
            { FeedConsent().grant(now) }, RequestLog(), clock = { now },
        )
        val e = assertThrows<FeedHttpException> { gateway.latestNavs() }
        assertEquals(120L, e.retryAfterSeconds)
    }

    @Test
    fun `bse html soft-404 surfaces as 404, real csv parses`() {
        val consent = FeedConsent().grant(now)
        val html = "<!DOCTYPE html><html><head><title>BSE</title></head>" +
            "<body>app</body></html>"
        // Body sniffing (no content-type) and content-type both hit.
        assertTrue(isBseHtmlResponse(null, html.toByteArray()))
        assertTrue(isBseHtmlResponse("text/html; charset=utf-8", "x".toByteArray()))
        assertTrue(isBseHtmlResponse("application/xhtml+xml", "x".toByteArray()))
        assertTrue(isBseHtmlResponse(null, "  \n<HTML lang=en>".toByteArray()))
        assertFalse(isBseHtmlResponse("text/csv", "TradDt,ISIN".toByteArray()))
        assertFalse(isBseHtmlResponse(null, "TradDt,ISIN".toByteArray()))

        val gateway = FeedGateway(
            FakeFetcher(FetchResponse(200, html.toByteArray(), contentType = "text/html")),
            { consent }, RequestLog(), clock = { now },
        )
        val e = assertThrows<FeedHttpException> {
            gateway.bseEquityCloses(LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 26))
        }
        assertEquals(404, e.httpStatus)
    }

    @Test
    fun `empty bulk files are source failures, not successes`() {
        val consent = FeedConsent().grant(now)
        // AMFI header only: zero usable rows.
        val amfi = FeedGateway(
            FakeFetcher(ok("Scheme Code;ISIN;ISIN;Scheme Name;Plan;Option;NAV;Date\n")),
            { consent }, RequestLog(), clock = { now },
        )
        assertThrows<IllegalArgumentException> { amfi.latestNavs() }

        // BSE header only.
        val bseCsv = "TradDt,FinInstrmId,ISIN,TckrSymb,SctySrs,ClsPric,PrvsClsgPric\n"
        val bse = FeedGateway(
            FakeFetcher(ok(bseCsv)), { consent }, RequestLog(), clock = { now },
        )
        assertThrows<IllegalArgumentException> {
            bse.bseEquityCloses(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26))
        }

        // mfapi with an empty data array.
        val mfapiBody = """{"meta":{"scheme_code":135762,"scheme_name":"Axis"},
            "data":[],"status":"SUCCESS"}"""
        val mf = FeedGateway(
            FakeFetcher(ok(mfapiBody)), { consent }, RequestLog(), clock = { now },
        )
        assertThrows<IllegalArgumentException> { mf.latestNav("135762") }
    }
}
