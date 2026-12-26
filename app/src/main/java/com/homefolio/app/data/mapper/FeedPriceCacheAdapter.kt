package com.homefolio.app.data.mapper

import com.homefolio.feeds.AmfiNav
import com.homefolio.feeds.BhavcopyRow
import com.homefolio.feeds.MfApiHistory
import com.homefolio.feeds.NseBhavcopyParser
import com.homefolio.feeds.PriceCache
import com.homefolio.feeds.PricePoint
import com.homefolio.feeds.Staleness
import com.homefolio.feeds.StalenessPolicy
import com.homefolio.feeds.YahooChart
import com.homefolio.ledger.PriceQuote
import com.homefolio.model.Instrument
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * core:feeds -> core:ledger price quotes, over the core [PriceCache].
 *
 * Feed keys are public identifiers only: MF scheme code, exchange symbol,
 * or ISIN as a last resort. No PAN, folio, quantity or amount ever becomes
 * a cache key. Yahoo symbols arrive as "RELIANCE.NS" and are normalised to
 * the bare exchange symbol so they join with bhavcopy rows for the same
 * instrument instead of forming a parallel, unmatched series.
 *
 * A price that is EXPIRED or FUTURE_DATED is not handed to valuation as a
 * current price: [quoteFor] returns null (holding shows "—" / missing
 * price) while [observationFor] still exposes the point and its staleness
 * so the UI can say "last price as of <date>". Missing is never zero.
 */
data class PriceObservation(
    val instrumentId: UUID,
    val point: PricePoint?,
    val staleness: Staleness?,
    /** True when the point may be used as a current valuation price. */
    val usable: Boolean,
)

class FeedPriceCacheAdapter(
    private val cache: PriceCache = PriceCache(),
    private val policy: StalenessPolicy = StalenessPolicy(),
) {
    /** Previous close by feed key, captured from bhavcopy rows (the core
     *  cache keeps only the latest point, so day-change needs this). */
    private val previousCloseByKey = mutableMapOf<String, BigDecimal>()

    /** AMFI category heading by scheme code / ISIN, from NAVAll heading
     *  lines. Feeds MF tax classification; not a price, never sent anywhere. */
    private val categoryByKey = mutableMapOf<String, String>()

    /** Public feed identifier for an instrument, or null if it has none. */
    fun feedKey(instrument: Instrument): String? =
        instrument.schemeCode?.takeIf { it.isNotBlank() }
            ?: instrument.symbol?.takeIf { it.isNotBlank() }?.let { normaliseSymbol(it) }
            ?: instrument.isin?.takeIf { it.isNotBlank() }

    fun put(point: PricePoint): Boolean = cache.put(normalised(point))

    /** Returns how many points became the cached latest value. */
    fun putAll(points: Iterable<PricePoint>): Int =
        points.count { put(it) }

    fun putAmfi(rows: Iterable<AmfiNav>, fetchedAt: Instant): Int {
        val list = rows.toList()
        for (row in list) {
            val category = row.category?.takeIf { it.isNotBlank() } ?: continue
            categoryByKey[row.schemeCode] = category
            row.isinGrowthOrPayout?.let { categoryByKey[it.uppercase()] = category }
            row.isinReinvestment?.let { categoryByKey[it.uppercase()] = category }
        }
        return putAll(list.map { it.toPricePoint(fetchedAt) })
    }

    /** AMFI category heading for an instrument, when a NAV refresh has seen it. */
    fun categoryFor(instrument: Instrument): String? =
        instrument.schemeCode?.let { categoryByKey[it] }
            ?: instrument.isin?.uppercase()?.let { categoryByKey[it] }

    fun putMfApiHistory(history: MfApiHistory, fetchedAt: Instant): Int =
        putAll(history.toPricePoints(fetchedAt))

    /** Equity (EQ series) rows only; prev-close is kept for day change. */
    fun putBhavcopy(rows: List<BhavcopyRow>, fetchedAt: Instant): Int {
        val equities = NseBhavcopyParser.equities(rows)
        for (row in equities) {
            row.prevClose?.takeIf { it.signum() > 0 }?.let {
                previousCloseByKey[normaliseSymbol(row.symbol)] = it
            }
        }
        return putAll(equities.map { it.toPricePoint(fetchedAt) })
    }

    fun putYahoo(chart: YahooChart, fetchedAt: Instant): Int =
        putAll(chart.toPricePoints(fetchedAt))

    fun observationFor(instrument: Instrument, today: LocalDate): PriceObservation {
        val key = feedKey(instrument)
            ?: return PriceObservation(instrument.id, null, null, usable = false)
        val point = cache.bestFor(key)
            ?: return PriceObservation(instrument.id, null, null, usable = false)
        val staleness = policy.classify(point.asOf, today)
        return PriceObservation(
            instrumentId = instrument.id,
            point = point,
            staleness = staleness,
            usable = policy.isUsable(point.asOf, today),
        )
    }

    /** Valuation-ready quote, or null when missing/expired/future-dated. */
    fun quoteFor(instrument: Instrument, today: LocalDate): PriceQuote? {
        val observation = observationFor(instrument, today)
        val point = observation.point ?: return null
        if (!observation.usable) return null
        val key = feedKey(instrument)
        return PriceQuote(
            instrumentId = instrument.id,
            pricePerUnit = point.price,
            previousPricePerUnit = key?.let { previousCloseByKey[it] },
            asOfDate = point.asOf,
        )
    }

    fun quotesFor(
        instruments: Collection<Instrument>,
        today: LocalDate,
    ): Map<UUID, PriceQuote> = instruments
        .mapNotNull { instrument -> quoteFor(instrument, today)?.let { instrument.id to it } }
        .toMap()

    /** Instruments with no usable price; the refresh planner's input. */
    fun needingRefresh(
        instruments: Collection<Instrument>,
        today: LocalDate,
    ): List<Instrument> = instruments.filter { !observationFor(it, today).usable }

    fun size(): Int = cache.size()

    fun clear() {
        cache.clear()
        previousCloseByKey.clear()
        categoryByKey.clear()
    }

    private fun normalised(point: PricePoint): PricePoint {
        val key = normaliseSymbol(point.instrumentId)
        return if (key == point.instrumentId) point else point.copy(instrumentId = key)
    }

    companion object {
        /** "RELIANCE.NS" / "RELIANCE.BO" -> "RELIANCE"; scheme codes untouched. */
        fun normaliseSymbol(raw: String): String {
            val trimmed = raw.trim().uppercase()
            return when {
                trimmed.endsWith(".NS") -> trimmed.removeSuffix(".NS")
                trimmed.endsWith(".BO") -> trimmed.removeSuffix(".BO")
                else -> trimmed
            }
        }
    }
}
