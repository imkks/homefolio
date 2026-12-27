package com.homefolio.feeds

import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A single end-of-day price. Prices are always [BigDecimal], never Double. */
data class PricePoint(
    /** Scheme code (MF) or exchange symbol (equity). Never a PAN/account id. */
    val instrumentId: String,
    val price: BigDecimal,
    /** Valuation/trade date the price belongs to (not the download date). */
    val asOf: LocalDate,
    val fetchedAt: Instant,
    val source: FeedSource,
) {
    init {
        require(instrumentId.isNotBlank())
        require(price.signum() > 0) { "Price must be positive; missing prices are absent, not zero" }
    }
}

enum class Staleness { FRESH, STALE, EXPIRED, FUTURE_DATED }

/**
 * Calendar-day thresholds (weekends/holidays make 1-day-old prices normal).
 * FRESH: show normally. STALE: show with "as of <date>" badge.
 * EXPIRED: do not present as a current value. FUTURE_DATED: clock/data error.
 */
data class StalenessPolicy(
    val freshWithinDays: Long = 2,
    val usableWithinDays: Long = 7,
) {
    init {
        require(freshWithinDays >= 0 && usableWithinDays >= freshWithinDays)
    }

    fun classify(asOf: LocalDate, today: LocalDate): Staleness {
        val age = ChronoUnit.DAYS.between(asOf, today)
        return when {
            age < 0 -> Staleness.FUTURE_DATED
            age <= freshWithinDays -> Staleness.FRESH
            age <= usableWithinDays -> Staleness.STALE
            else -> Staleness.EXPIRED
        }
    }

    fun isUsable(asOf: LocalDate, today: LocalDate): Boolean =
        classify(asOf, today) in setOf(Staleness.FRESH, Staleness.STALE)
}

/**
 * Latest-price cache keyed by (source, instrument). A put never regresses:
 * an older as-of date (e.g. a stale scheme row still present in NAVAll, or a
 * holiday bhavcopy re-serving the previous session) cannot overwrite newer.
 */
class PriceCache(
    private val policy: StalenessPolicy = StalenessPolicy(),
    /** IST today; feed as-of dates are IST valuation dates. */
    private val today: () -> LocalDate = { LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")) },
) {
    private val latest = HashMap<Pair<FeedSource, String>, PricePoint>()

    /** Returns true if [point] became the cached value. */
    fun put(point: PricePoint): Boolean {
        // A future-dated point would win every comparison and then block
        // the real (earlier-dated) price from ever replacing it.
        if (point.asOf.isAfter(today())) return false
        val key = point.source to point.instrumentId
        val existing = latest[key]
        val wins = existing == null ||
            point.asOf > existing.asOf ||
            (point.asOf == existing.asOf && point.fetchedAt > existing.fetchedAt)
        if (wins) latest[key] = point
        return wins
    }

    fun putAll(points: Iterable<PricePoint>): Int = points.count { put(it) }

    fun get(source: FeedSource, instrumentId: String): PricePoint? =
        latest[source to instrumentId]

    /** Best point for an instrument across sources: newest as-of wins. */
    fun bestFor(instrumentId: String): PricePoint? =
        latest.values.filter { it.instrumentId == instrumentId }
            .maxWithOrNull(compareBy({ it.asOf }, { it.fetchedAt }))

    /** Instruments whose cached price is expired (or missing) and need a refresh. */
    fun needingRefresh(instrumentIds: Collection<String>, today: LocalDate): List<String> =
        instrumentIds.filter { id ->
            val p = bestFor(id)
            p == null || !policy.isUsable(p.asOf, today)
        }

    fun size(): Int = latest.size

    fun clear() = latest.clear()

    companion object {
        /** How long a fetched price may be reused before refetching at all. */
        val DEFAULT_REFETCH_AFTER: Duration = Duration.ofHours(12)
    }
}
