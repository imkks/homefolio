package com.homefolio.app.data.feeds

import com.homefolio.database.PriceEntity
import com.homefolio.feeds.FeedConsent
import com.homefolio.feeds.FeedSource
import com.homefolio.feeds.FetchResponse
import com.homefolio.feeds.Fetcher
import com.homefolio.feeds.NiftyBenchmark
import com.homefolio.feeds.RequestLogEntry
import com.homefolio.feeds.RequestOutcome
import com.homefolio.feeds.RequestPurpose
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Benchmark fetch inside price refresh: consent-gated, request-logged,
 * cached as Room price observations under the fixed benchmark instrument.
 */
class BenchmarkRefreshTest {

    private val now: Instant = Instant.parse("2026-12-26T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 26)

    private val benchmarkBody = """
        {"meta":{"scheme_code":120716,
        "scheme_name":"UTI Nifty 50 Index Fund - Direct Plan - Growth",
        "isin_growth":"INF789F01XA0","isin_div_reinvestment":null},
        "data":[{"date":"24-12-2026","nav":"178.08050"},
                {"date":"23-12-2026","nav":"179.80000"}],
        "status":"SUCCESS"}
    """.trimIndent()

    private fun refresher(
        fetcher: Fetcher,
        written: MutableList<PriceEntity>,
        logged: MutableList<RequestLogEntry>,
    ) = PriceRefresher(
        fetcher = fetcher,
        writePrices = { written += it },
        recordLog = { logged += it },
        clock = { now },
        todayIst = { today },
        fetchBenchmark = true,
    )

    @Test
    fun `no consent means no benchmark network and a blocked log entry`() = runBlocking {
        var calls = 0
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { calls++; FetchResponse(200, ByteArray(0)) },
            written, logged,
        ).refresh(emptyList(), FeedConsent())
        assertEquals(0, calls)
        assertTrue(written.isEmpty())
        assertTrue(result.blockedNoConsent)
        val entry = logged.single { it.source == FeedSource.BENCHMARK_NIFTY50 }
        assertEquals(RequestPurpose.BENCHMARK_HISTORY, entry.purpose)
        assertEquals(RequestOutcome.BLOCKED_NO_CONSENT, entry.outcome)
    }

    @Test
    fun `consented refresh caches benchmark observations and logs fixed code`() = runBlocking {
        val urls = mutableListOf<String>()
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { url ->
                urls += url
                FetchResponse(200, benchmarkBody.toByteArray())
            },
            written, logged,
        ).refresh(emptyList(), FeedConsent().grant(now))
        assertEquals(
            listOf("https://api.mfapi.in/mf/120716?startDate=2016-12-26"),
            urls,
        )
        assertEquals(2, written.size)
        assertTrue(written.all { it.instrumentId == NiftyBenchmark.INSTRUMENT_ID })
        assertTrue(written.all { it.source == FeedSource.BENCHMARK_NIFTY50.name })
        assertTrue(written.all { it.feedInstrumentKey == "120716" })
        val latest = written.maxByOrNull { it.asOf }!!
        assertEquals(LocalDate.of(2026, 12, 24), latest.asOf)
        assertEquals(BigDecimal("178.08050"), latest.price)
        // Benchmark rows are not counted as updated holdings.
        assertEquals(0, result.updatedInstruments)
        assertTrue(result.sourcesSucceeded.contains(FeedSource.BENCHMARK_NIFTY50))
        val entry = logged.single { it.source == FeedSource.BENCHMARK_NIFTY50 }
        assertEquals(RequestOutcome.SUCCESS, entry.outcome)
        assertTrue(entry.describe().contains("scheme code 120716"), entry.describe())
    }

    @Test
    fun `benchmark failure keeps cache and reports failed source`() = runBlocking {
        val written = mutableListOf<PriceEntity>()
        val logged = mutableListOf<RequestLogEntry>()
        val result = refresher(
            Fetcher { throw java.io.IOException("offline") },
            written, logged,
        ).refresh(emptyList(), FeedConsent().grant(now))
        assertTrue(written.isEmpty())
        assertTrue(result.sourcesFailed.contains(FeedSource.BENCHMARK_NIFTY50))
        assertTrue(
            logged.any {
                it.source == FeedSource.BENCHMARK_NIFTY50 &&
                    it.outcome == RequestOutcome.NETWORK_ERROR
            },
        )
    }
}
