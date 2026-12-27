package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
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
        val consent = FeedConsent().grant(now) // Yahoo off by default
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
        val consent = FeedConsent().grant(now).withToggle(FeedSource.MFAPI_HISTORY, true) // explicit opt-in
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
        assertThrows<IllegalArgumentException> { Endpoints.yahooChart("ABCDE1234F") }
        assertThrows<IllegalArgumentException> { Endpoints.mfApiHistory("ABCDE1234F") }
        assertEquals(
            "https://nsearchives.nseindia.com/content/cm/BhavCopy_NSE_CM_0_0_0_20261224_F_0000.csv.zip",
            Endpoints.nseBhavcopyZip(LocalDate.of(2026, 12, 24)),
        )
        assertEquals("RELIANCE.NS", Endpoints.yahooSymbol("RELIANCE"))
        assertEquals(
            "https://query1.finance.yahoo.com/v8/finance/chart/RELIANCE.NS?range=1mo&interval=1d",
            Endpoints.yahooChart("RELIANCE.NS"),
        )
    }

    @Test
    fun `url source and logged identifiers must agree, no toggle bypass`() {
        val fetcher = FakeFetcher(ok("{}"))
        val log = RequestLog()
        val consent = FeedConsent().grant(now) // mfapi/yahoo opt-in OFF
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
                Endpoints.yahooChart("RELIANCE.NS"),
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
        val yGateway = FeedGateway(
            FakeFetcher(ok(yahooBody)), { consent }, RequestLog(), clock = { now },
        )
        assertThrows<IllegalArgumentException> { yGateway.yahooFallback("RELIANCE") }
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
}
