package com.homefolio.feeds

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fix round 2 synthetic tests: Yahoo split un-adjustment + prev_close
 * pairing + .BO fallback, legacy consent-trap signature/repair,
 * feed-state codec/empty-retry cap, lookup rotation.
 */
class FeedFixRound2Test {

    private fun assertBd(expected: String, actual: BigDecimal?) {
        assertTrue(
            actual != null && BigDecimal(expected).compareTo(actual) == 0,
            "expected $expected but was $actual",
        )
    }

    // Epoch seconds for IST midnights: 2026-12-21..24.
    private fun istEpoch(date: LocalDate): Long =
        date.atStartOfDay(java.time.ZoneId.of("Asia/Kolkata"))
            .toEpochSecond()

    @Test
    fun `yahoo pre-split closes are un-adjusted and prev close pairs`() {
        // 2:1 split ex 24 Dec: Yahoo serves 21-23 Dec closes halved
        // (50, 51, 52 for traded 100, 102, 104); 24 Dec close 53 is
        // post-split. Stored closes must be as traded, and the
        // ex-date prev_close is the un-adjusted 104 (per old share),
        // matching bhavcopy prev_close semantics.
        val d21 = istEpoch(LocalDate.of(2026, 12, 21))
        val d22 = istEpoch(LocalDate.of(2026, 12, 22))
        val d23 = istEpoch(LocalDate.of(2026, 12, 23))
        val d24 = istEpoch(LocalDate.of(2026, 12, 24))
        val body = """{"chart":{"result":[{"meta":{"symbol":"ABC.NS",
            "currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},
            "timestamp":[$d21,$d22,$d23,$d24],
            "events":{"splits":{"$d24":{"date":$d24,"numerator":2,
            "denominator":1}}},
            "indicators":{"quote":[{"close":[50.0,51.0,52.0,53.0]}]}}],
            "error":null}}"""
        val chart = YahooChartParser.parse(body)
        assertEquals(
            listOf("100", "102", "104", "53"),
            chart.closes.map { it.nav.stripTrailingZeros().toPlainString() },
        )
        assertBd("2", chart.splits[LocalDate.of(2026, 12, 24)])
        val withPrev = chart.closesWithPrev
        assertNull(withPrev[0].prevClose)
        assertBd("100", withPrev[1].prevClose)
        assertBd("104", withPrev[3].prevClose)
    }

    @Test
    fun `yahoo null bar breaks prev close pairing`() {
        val d21 = istEpoch(LocalDate.of(2026, 12, 21))
        val d22 = istEpoch(LocalDate.of(2026, 12, 22))
        val d23 = istEpoch(LocalDate.of(2026, 12, 23))
        val body = """{"chart":{"result":[{"meta":{"symbol":"ABC.NS",
            "currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},
            "timestamp":[$d21,$d22,$d23],
            "indicators":{"quote":[{"close":[100.0,null,103.0]}]}}],
            "error":null}}"""
        val chart = YahooChartParser.parse(body)
        assertEquals(2, chart.closesWithPrev.size)
        // 23 Dec must not pair prev_close across the null 22 Dec bar.
        assertNull(chart.closesWithPrev[1].prevClose)
    }

    @Test
    fun `yahoo ns miss falls back to bo and bse preference reverses`() {
        val urls = mutableListOf<String>()
        val d24 = istEpoch(LocalDate.of(2026, 12, 24))
        fun body(symbol: String) =
            """{"chart":{"result":[{"meta":{"symbol":"$symbol",
            "currency":"INR","exchangeTimezoneName":"Asia/Kolkata"},
            "timestamp":[$d24],
            "indicators":{"quote":[{"close":[10.0]}]}}],"error":null}}"""
        val gateway = FeedGateway(
            fetcher = Fetcher { url ->
                urls += url
                if (url.contains("ABC.NS")) {
                    FetchResponse(404, ByteArray(0))
                } else {
                    FetchResponse(200, body("ABC.BO").toByteArray())
                }
            },
            consent = { FeedConsent().grant(Instant.now()) },
            log = RequestLog(),
            rateLimit = RateLimitPolicy(
                minIntervalPerSource = java.time.Duration.ZERO,
            ),
        )
        val chart = gateway.yahooFallback("ABC")
        assertEquals("ABC.BO", chart.symbol)
        assertTrue(urls[0].contains("ABC.NS"), urls.toString())
        assertTrue(urls[1].contains("ABC.BO"), urls.toString())

        urls.clear()
        val bseGateway = FeedGateway(
            fetcher = Fetcher { url ->
                urls += url
                FetchResponse(200, body("ABC.BO").toByteArray())
            },
            consent = { FeedConsent().grant(Instant.now()) },
            log = RequestLog(),
            rateLimit = RateLimitPolicy(
                minIntervalPerSource = java.time.Duration.ZERO,
            ),
        )
        bseGateway.yahooFallback("ABC", preferBse = true)
        assertEquals(1, urls.size)
        assertTrue(urls.single().contains("ABC.BO"), urls.toString())
    }

    @Test
    fun `yahoo 429 does not try the other suffix`() {
        var calls = 0
        val gateway = FeedGateway(
            fetcher = Fetcher {
                calls++
                FetchResponse(429, ByteArray(0), retryAfterSeconds = 60)
            },
            consent = { FeedConsent().grant(Instant.now()) },
            log = RequestLog(),
            rateLimit = RateLimitPolicy(
                minIntervalPerSource = java.time.Duration.ZERO,
            ),
        )
        assertThrows<FeedHttpException> { gateway.yahooFallback("ABC") }
        assertEquals(1, calls)
    }

    @Test
    fun `legacy consent trap signature and repair`() {
        val now = Instant.parse("2026-12-26T10:00:00Z")
        // Old bug pattern: AMFI on, every other source explicitly off.
        val trapped = FeedConsent(
            state = ConsentState.GRANTED,
            decidedAt = now,
            toggles = FeedSource.entries.associateWith {
                it == FeedSource.AMFI_NAV
            },
        )
        assertTrue(trapped.hasLegacyConsentTrapSignature())
        val repaired = trapped.repairedLegacyConsentTrap()
        assertFalse(repaired.hasLegacyConsentTrapSignature())
        // Defaults back on; default-off sources stay off.
        assertTrue(repaired.canFetch(FeedSource.NSE_BHAVCOPY))
        assertTrue(repaired.canFetch(FeedSource.YAHOO_CHART))
        assertFalse(repaired.canFetch(FeedSource.NPS_NAV))
        assertFalse(repaired.canFetch(FeedSource.EQUITY_METADATA))

        // Missing toggle rows = defaults apply, nothing trapped.
        val plainGrant = FeedConsent().grant(now)
        assertFalse(plainGrant.hasLegacyConsentTrapSignature())
        // Two sources on is a deliberate choice, not the trap.
        val twoOn = trapped.copy(
            toggles = trapped.toggles +
                (FeedSource.NSE_BHAVCOPY to true),
        )
        assertFalse(twoOn.hasLegacyConsentTrapSignature())
        // Not granted: never the trap.
        assertFalse(
            trapped.copy(state = ConsentState.DENIED)
                .hasLegacyConsentTrapSignature(),
        )
    }

    @Test
    fun `feed state codec round trips and corrupt values degrade`() {
        val id = UUID.randomUUID()
        val snapshot = FeedStateSnapshot(
            nseNoDataDays = setOf(LocalDate.of(2026, 12, 25)),
            nseEmptyRetries = mapOf(LocalDate.of(2026, 12, 24) to 2),
            bseNoDataDays = setOf(LocalDate.of(2026, 12, 23)),
            gapCooldownUntil = Instant.parse("2026-12-26T16:00:00Z"),
            mfapiAttemptedAt = mapOf(
                id to Instant.parse("2026-12-26T10:00:00Z"),
            ),
        )
        val decoded = FeedStateCodec.decode(FeedStateCodec.encode(snapshot))
        assertEquals(snapshot.nseNoDataDays, decoded.nseNoDataDays)
        assertEquals(snapshot.nseEmptyRetries, decoded.nseEmptyRetries)
        assertEquals(snapshot.bseNoDataDays, decoded.bseNoDataDays)
        assertEquals(snapshot.gapCooldownUntil, decoded.gapCooldownUntil)
        assertEquals(snapshot.mfapiAttemptedAt, decoded.mfapiAttemptedAt)

        val corrupt = FeedStateCodec.decode(
            mapOf(
                FeedStateKeys.NSE_NO_DATA to "not-a-date,,2026-13-99",
                FeedStateKeys.NSE_EMPTY_RETRIES to "junk=0,2026-12-24=x",
                FeedStateKeys.MFAPI_ATTEMPTED to "nope=1",
            ),
        )
        assertTrue(corrupt.nseNoDataDays.isEmpty())
        assertTrue(corrupt.nseEmptyRetries.isEmpty())
        assertTrue(corrupt.mfapiAttemptedAt.isEmpty())
    }

    @Test
    fun `empty bhavcopy retries cap at three then no-data`() {
        val date = LocalDate.of(2026, 12, 24)
        var state = FeedStateSnapshot()
        state = state.recordEmptyFile(FeedSource.NSE_BHAVCOPY, date)
        assertEquals(1, state.nseEmptyRetries[date])
        assertTrue(date !in state.nseNoDataDays)
        state = state.recordEmptyFile(FeedSource.NSE_BHAVCOPY, date)
        assertEquals(2, state.nseEmptyRetries[date])
        state = state.recordEmptyFile(FeedSource.NSE_BHAVCOPY, date)
        assertTrue(date in state.nseNoDataDays)
        assertTrue(date !in state.nseEmptyRetries)
        // Pruning drops out-of-window state.
        val pruned = state.pruned(
            nseWindowStart = LocalDate.of(2026, 12, 25),
            bseWindowStart = LocalDate.of(2026, 12, 25),
        )
        assertTrue(pruned.nseNoDataDays.isEmpty())
    }

    @Test
    fun `lookup rotation puts never attempted first then oldest`() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val c = UUID.randomUUID()
        val attempted = mapOf(
            a to Instant.parse("2026-12-26T10:00:00Z"),
            b to Instant.parse("2026-12-25T10:00:00Z"),
        )
        val rotated = rotateByAttempt(listOf(a, b, c), attempted) { it }
        assertEquals(listOf(c, b, a), rotated)
    }
}
