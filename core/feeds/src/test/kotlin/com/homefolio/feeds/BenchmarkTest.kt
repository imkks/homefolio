package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Benchmark proxy fetch: consent gate, fixed identifier, validation. */
class BenchmarkTest {

    private val now: Instant = Instant.parse("2026-12-26T10:00:00Z")

    private fun body(schemeCode: Int, schemeName: String) = """
        {"meta":{"fund_house":"UTI Mutual Fund","scheme_type":"Open Ended Schemes",
        "scheme_category":"Other Scheme - Index Funds","scheme_code":$schemeCode,
        "scheme_name":"$schemeName","isin_growth":"INF789F01XA0",
        "isin_div_reinvestment":null},
        "data":[{"date":"24-12-2026","nav":"178.08050"},
                {"date":"23-12-2026","nav":"179.80000"}],
        "status":"SUCCESS"}
    """.trimIndent()

    private class FakeFetcher(val body: String) : Fetcher {
        val requestedUrls = mutableListOf<String>()
        override fun fetch(url: String): FetchResponse {
            requestedUrls += url
            return FetchResponse(200, body.toByteArray())
        }
    }

    @Test
    fun `benchmark blocked before consent, attempt logged, no network`() {
        val fetcher = FakeFetcher(body(120716, "UTI Nifty 50 Index Fund - Direct Plan - Growth"))
        val log = RequestLog()
        val gateway = FeedGateway(fetcher, { FeedConsent() }, log, clock = { now })
        assertThrows<ConsentRequiredException> { gateway.benchmarkHistory() }
        assertTrue(fetcher.requestedUrls.isEmpty())
        val entry = log.all().single()
        assertEquals(FeedSource.BENCHMARK_NIFTY50, entry.source)
        assertEquals(RequestPurpose.BENCHMARK_HISTORY, entry.purpose)
        assertEquals(RequestOutcome.BLOCKED_NO_CONSENT, entry.outcome)
    }

    @Test
    fun `benchmark on by default after consent, fixed code only is sent and logged`() {
        // The scheme code is a public constant, identical for every user,
        // so this source follows the bulk-file default — unlike per-holding
        // mfapi lookups, which stay opt-in.
        val consent = FeedConsent().grant(now)
        assertTrue(consent.canFetch(FeedSource.BENCHMARK_NIFTY50))
        assertFalse(consent.canFetch(FeedSource.MFAPI_HISTORY))

        val fetcher = FakeFetcher(body(120716, "UTI Nifty 50 Index Fund - Direct Plan - Growth"))
        val log = RequestLog()
        val gateway = FeedGateway(fetcher, { consent }, log, clock = { now })
        val history = gateway.benchmarkHistory(LocalDate.of(2016, 12, 26))
        assertEquals("120716", history.schemeCode)
        assertEquals(2, history.navs.size)
        assertEquals(
            "https://api.mfapi.in/mf/120716?startDate=2016-12-26",
            fetcher.requestedUrls.single(),
        )
        val entry = log.all().single()
        assertEquals(
            listOf(SentIdentifier.SchemeCode("120716")),
            entry.identifiersSent,
        )
        assertEquals(RequestOutcome.SUCCESS, entry.outcome)
    }

    @Test
    fun `benchmark toggle off blocks fetch after consent`() {
        val consent = FeedConsent().grant(now)
            .withToggle(FeedSource.BENCHMARK_NIFTY50, false)
        val fetcher = FakeFetcher(body(120716, "UTI Nifty 50 Index Fund - Direct Plan - Growth"))
        val log = RequestLog()
        val gateway = FeedGateway(fetcher, { consent }, log, clock = { now })
        assertThrows<SourceDisabledException> { gateway.benchmarkHistory() }
        assertTrue(fetcher.requestedUrls.isEmpty())
        assertEquals(RequestOutcome.BLOCKED_SOURCE_DISABLED, log.all().single().outcome)
    }

    @Test
    fun `wrong scheme upstream is rejected, never silently benchmarked`() {
        val consent = FeedConsent().grant(now)
        val fetcher = FakeFetcher(body(125497, "SBI Small Cap Fund - Direct Plan - Growth"))
        val gateway = FeedGateway(fetcher, { consent }, RequestLog(), clock = { now })
        assertThrows<IllegalArgumentException> { gateway.benchmarkHistory() }
    }
}
