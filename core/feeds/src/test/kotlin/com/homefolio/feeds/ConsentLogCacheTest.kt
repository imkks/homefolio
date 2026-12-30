package com.homefolio.feeds

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConsentLogCacheTest {
    private val now: Instant = Instant.parse("2026-12-25T10:00:00Z")

    @Test
    fun `no fetch before consent, bulk and per-holding fallback on after grant`() {
        val fresh = FeedConsent()
        FeedSource.entries.forEach { assertFalse(fresh.canFetch(it), "$it before consent") }

        val granted = fresh.grant(now)
        assertTrue(granted.canFetch(FeedSource.AMFI_NAV))
        // Per-holding fallback defaults ON under the grant (Chavanni
        // lookups.py), disclosed in the consent dialog.
        assertTrue(granted.canFetch(FeedSource.MFAPI_HISTORY))
        assertTrue(granted.canFetch(FeedSource.NSE_BHAVCOPY))
        assertTrue(granted.canFetch(FeedSource.BSE_BHAVCOPY))
        assertTrue(granted.canFetch(FeedSource.YAHOO_CHART))
        // NPS / equity metadata stay off by default.
        assertFalse(granted.canFetch(FeedSource.NPS_NAV))
        assertFalse(granted.canFetch(FeedSource.EQUITY_METADATA))

        // ...and the user can switch the fallback off again.
        val yahooOff = granted.withToggle(FeedSource.YAHOO_CHART, false)
        assertFalse(yahooOff.canFetch(FeedSource.YAHOO_CHART))

        val amfiOff = granted.withToggle(FeedSource.AMFI_NAV, false)
        assertFalse(amfiOff.canFetch(FeedSource.AMFI_NAV))

        val revoked = granted.revoke(now)
        FeedSource.entries.forEach { assertFalse(revoked.canFetch(it)) }
    }

    @Test
    fun `toggling alone never grants consent`() {
        val toggled = FeedConsent().withToggle(FeedSource.AMFI_NAV, true)
        assertFalse(toggled.canFetch(FeedSource.AMFI_NAV))
    }

    @Test
    fun `single switch grant enables defaults, not only that source`() {
        // The consent trap: flipping AMFI on from NOT_ASKED used to
        // write every other source off forever.
        val granted = FeedConsent().grantEnabling(
            now, mapOf(FeedSource.AMFI_NAV to true),
        )
        assertEquals(ConsentState.GRANTED, granted.state)
        assertTrue(granted.canFetch(FeedSource.AMFI_NAV))
        assertTrue(granted.canFetch(FeedSource.NSE_BHAVCOPY))
        assertTrue(granted.canFetch(FeedSource.BSE_BHAVCOPY))
        assertTrue(granted.canFetch(FeedSource.MFAPI_HISTORY))
        assertTrue(granted.canFetch(FeedSource.YAHOO_CHART))
        assertTrue(granted.canFetch(FeedSource.BENCHMARK_NIFTY50))
        assertFalse(granted.canFetch(FeedSource.NPS_NAV))
        assertFalse(granted.canFetch(FeedSource.EQUITY_METADATA))

        // Naming NPS explicitly brings it on, defaults still apply.
        val npsOn = FeedConsent().grantEnabling(
            now, mapOf(FeedSource.NPS_NAV to true),
        )
        assertTrue(npsOn.canFetch(FeedSource.NPS_NAV))
        assertTrue(npsOn.canFetch(FeedSource.AMFI_NAV))

        // An explicit pre-grant off toggle is preserved.
        val preserved = FeedConsent()
            .withToggle(FeedSource.YAHOO_CHART, false)
            .grantEnabling(now, mapOf(FeedSource.AMFI_NAV to true))
        assertFalse(preserved.canFetch(FeedSource.YAHOO_CHART))
        assertTrue(preserved.canFetch(FeedSource.MFAPI_HISTORY))
    }

    @Test
    fun `request log describes what left the phone, bulk means nothing`() {
        val log = RequestLog()
        log.record(
            RequestLogEntry(
                now, FeedSource.AMFI_NAV, RequestPurpose.LATEST_NAV_BULK,
                listOf(SentIdentifier.NoneBulk), 3_000_000, RequestOutcome.SUCCESS, 200,
            ),
        )
        log.record(
            RequestLogEntry(
                now, FeedSource.MFAPI_HISTORY, RequestPurpose.NAV_HISTORY,
                listOf(SentIdentifier.SchemeCode("125497")), 12_345, RequestOutcome.SUCCESS, 200,
            ),
        )
        assertEquals(3_012_345L, log.totalResponseBytes())
        assertTrue(log.all()[0].describe().contains("nothing about you"))
        assertTrue(log.all()[1].describe().contains("scheme code 125497"))
    }

    @Test
    fun `pan-shaped or non-digit identifiers cannot be represented`() {
        assertThrows<IllegalArgumentException> { SentIdentifier.Symbol("ABCDE1234F") }
        assertThrows<IllegalArgumentException> { SentIdentifier.SchemeCode("125497;DROP") }
        assertThrows<IllegalArgumentException> {
            RequestLogEntry(
                now, FeedSource.AMFI_NAV, RequestPurpose.LATEST_NAV_BULK,
                emptyList(), 0, RequestOutcome.SUCCESS,
            )
        }
    }

    @Test
    fun `staleness classification`() {
        val policy = StalenessPolicy()
        val today = LocalDate.of(2026, 12, 25)
        assertEquals(Staleness.FRESH, policy.classify(LocalDate.of(2026, 12, 24), today))
        assertEquals(Staleness.FRESH, policy.classify(LocalDate.of(2026, 12, 23), today))
        assertEquals(Staleness.STALE, policy.classify(LocalDate.of(2026, 12, 20), today))
        assertEquals(Staleness.EXPIRED, policy.classify(LocalDate.of(2026, 12, 1), today))
        assertEquals(Staleness.FUTURE_DATED, policy.classify(LocalDate.of(2026, 12, 26), today))
    }

    @Test
    fun `cache never regresses to an older as-of date`() {
        val cache = PriceCache()
        val newer = PricePoint("125497", BigDecimal("45.12"), LocalDate.of(2026, 12, 24), now, FeedSource.AMFI_NAV)
        val older = PricePoint("125497", BigDecimal("44.00"), LocalDate.of(2017, 6, 14), now, FeedSource.AMFI_NAV)
        assertTrue(cache.put(newer))
        assertFalse(cache.put(older)) // stale NAVAll row must not win
        assertEquals(BigDecimal("45.12"), cache.get(FeedSource.AMFI_NAV, "125497")!!.price)
        assertEquals(
            listOf("999999"),
            cache.needingRefresh(listOf("125497", "999999"), LocalDate.of(2026, 12, 25)),
        )
    }

    @Test
    fun `rate limit spacing, backoff cap and retry-after`() {
        val policy = RateLimitPolicy()
        assertTrue(policy.mayRequestNow(null, now))
        assertFalse(policy.mayRequestNow(now, now.plusSeconds(1)))
        assertTrue(policy.mayRequestNow(now, now.plusSeconds(2)))
        assertEquals(Duration.ofSeconds(2), policy.backoffFor(1))
        assertEquals(Duration.ofSeconds(4), policy.backoffFor(2))
        assertEquals(Duration.ofMinutes(5), policy.backoffFor(30))
        assertEquals(Duration.ofMinutes(10), policy.backoffFor(1, Duration.ofMinutes(10)))
        assertTrue(policy.shouldRetry(1, 429))
        assertTrue(policy.shouldRetry(1, 503))
        assertFalse(policy.shouldRetry(1, 404))
        assertFalse(policy.shouldRetry(3, 503))
    }

    @Test
    fun `cache rejects future-dated points so real prices can still land`() {
        val cache = PriceCache(today = { LocalDate.of(2026, 12, 25) })
        val future = PricePoint(
            "125497", BigDecimal("99.00"), LocalDate.of(2027, 1, 10), now,
            FeedSource.AMFI_NAV,
        )
        assertFalse(cache.put(future))
        val real = PricePoint(
            "125497", BigDecimal("45.12"), LocalDate.of(2026, 12, 24), now,
            FeedSource.AMFI_NAV,
        )
        assertTrue(cache.put(real))
        assertEquals(BigDecimal("45.12"), cache.get(FeedSource.AMFI_NAV, "125497")!!.price)
    }
}
