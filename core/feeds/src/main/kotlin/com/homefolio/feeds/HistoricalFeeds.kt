package com.homefolio.feeds

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/**
 * Historical NAV/equity pure parsers. Transliteration of Chavanni
 * `core/feeds/historical_mf.py` (`parse_mfapi_nav_rows`, cutoff
 * arithmetic), `core/feeds/historical_equity.py` US parts
 * (`yahoo_us_symbol`, `is_us_exchange`, `_format_us_price`,
 * `_parse_yahoo_us_chart`, `iter_yahoo_chart_closes`) and
 * `core/feeds/benchmark.py` (`_parse_benchmark_payload`, TRI-keep
 * rule).
 *
 * NOT here: the captn3m0 bulk archives (zstd SQLite, multi-GB
 * decompressed — impractical on phone as-is, needs a trimmed
 * held-only subset + licence call), 31-Jan-2018 FMV seeding
 * (casparser-isin DB bundle size/licence), historical gap-fill
 * orchestration against stored prices, and US-price app wiring
 * (no foreign vertical). Indian Yahoo history already lives in
 * [YahooChartParser]; note it does not take recorded-split factors
 * (oracle `_parse_yahoo_chart` max(listed, recorded)) — flagged in
 * the parity report, caller must not double-adjust.
 */
object HistoricalMf {
    const val MAX_LOOKBACK_YEARS: Int = 15

    /**
     * Valid positive (date, NAV) pairs from an mfapi payload.
     * Bad entries are skipped, never zero-filled (oracle).
     */
    fun parseMfapiNavRows(payload: Map<String, Any?>): List<Pair<LocalDate, BigDecimal>> {
        val rawData = payload["data"] as? List<*> ?: return emptyList()
        if (rawData.isEmpty()) return emptyList()
        val out = ArrayList<Pair<LocalDate, BigDecimal>>()
        for (entry in rawData) {
            val map = entry as? Map<*, *> ?: continue
            val dRaw = (map["date"]?.toString() ?: "").pyStrip()
            val navRaw = when (val v = map["nav"]) {
                null -> ""
                is BigDecimal -> v.toPlainString()
                else -> v.toString()
            }.pyStrip()
            if (dRaw.isEmpty() || navRaw.isEmpty()) continue
            // datetime.strptime %d-%m-%Y: 1-2 digit day/month.
            val m = Regex("""^(\d{1,2})-(\d{1,2})-(\d{4})$""").matchEntire(dRaw)
                ?: continue
            val date = runCatching {
                LocalDate.of(
                    m.groupValues[3].toInt(),
                    m.groupValues[2].toInt(),
                    m.groupValues[1].toInt(),
                )
            }.getOrNull()?.takeIf { it.year >= 1 } ?: continue
            val nav = pythonDecimalOrNull(navRaw) ?: continue
            if (nav.signum() > 0) out += date to nav
        }
        return out
    }

    /**
     * Per-scheme history cutoff: default lookback, extended to a
     * week before the first trade, capped at [MAX_LOOKBACK_YEARS]
     * (oracle sync_historical_mf_navs cutoff arithmetic; 365-day
     * years, as the oracle computes them).
     */
    fun historyCutoff(
        today: LocalDate,
        firstTrade: LocalDate?,
        lookbackYears: Int = 5,
    ): LocalDate {
        val defaultCutoff = today.minusDays(365L * lookbackYears)
        val maxCutoff = today.minusDays(365L * MAX_LOOKBACK_YEARS)
        var cand = defaultCutoff
        if (firstTrade != null) {
            val ft = firstTrade.minusDays(7)
            if (ft.isBefore(cand)) cand = maxOf(ft, maxCutoff)
        }
        return cand
    }
}

object YahooUs {
    val DEFAULT_US_TIMEZONE: ZoneId = ZoneId.of("America/New_York")

    private val NON_US_EXCHANGES = setOf(
        "NSE", "BSE", "MCX", "NCDEX", "LSE", "LON", "XLON", "TSX", "TSE",
        "XTSE", "TSXV", "XETRA", "FRA", "XFRA", "AMS", "XAMS", "EPA",
        "XPAR", "SWX", "XSWX", "SIX", "HKEX", "HKG", "XHKG", "ASX",
        "XASX", "SGX", "XSES", "TYO", "JPX", "XTKS", "KRX", "XKOS",
        "TWSE", "SHG", "SHE",
    )

    /** BRK.B / BRK B / BRK/B -> BRK-B; null when not a plain US ticker. */
    fun yahooUsSymbol(ticker: String?): String? {
        val clean = (ticker ?: "").pyStrip().uppercase(Locale.ROOT)
            .pyCollapseWhitespace()
        if (clean.isEmpty() || ".." in clean ||
            ("/" in clean && clean.startsWith("/"))
        ) {
            return null
        }
        if (!Regex("""^[A-Z0-9][A-Z0-9.\-/ ^]{0,19}$""").matches(clean)) return null
        val sym = clean.replace(".", "-").replace(" ", "-").replace("/", "-")
        if ("--" in sym || sym.endsWith("-")) return null
        return sym
    }

    /** True when the stored exchange is blank or not known non-US. */
    fun isUsExchange(exchange: String?): Boolean =
        (exchange ?: "").pyStrip().uppercase(Locale.ROOT) !in NON_US_EXCHANGES

    /** Python round-half-even on the binary double, as Decimal. */
    internal fun pyRound(value: Double, places: Int): BigDecimal =
        BigDecimal(value).setScale(places, RoundingMode.HALF_EVEN)

    /** 4dp plain price, keeping 2dp when exact (oracle _format_us_price). */
    fun formatUsPrice(unadjusted: Double): BigDecimal {
        val d = pyRound(unadjusted, 4)
        val d2 = pyRound(unadjusted, 2)
        if (d.compareTo(d2) == 0) return d2
        var text = d.toPlainString().trimEnd('0')
        if (text.endsWith(".")) text += "0"
        return BigDecimal(text)
    }

    data class UsChart(
        val closes: List<Triple<LocalDate, BigDecimal, BigDecimal?>>,
        val splits: Map<LocalDate, Double>,
        val error: String?,
    )

    /**
     * Settled daily US closes dated in the exchange timezone.
     * Refuses on currency mismatch; skips a session that has not yet
     * closed; prev_close never pairs across a null bar. Split
     * factors are max(Yahoo listed, recorded) per ex-date.
     */
    fun parseYahooUsChart(
        payload: Map<String, Any?>,
        recordedSplits: Map<LocalDate, Double> = emptyMap(),
        expectedCurrency: String = "USD",
        nowUtc: Instant = Instant.now(),
    ): UsChart {
        val chart = payload["chart"] as? Map<*, *> ?: return UsChart(emptyList(), emptyMap(), null)
        val result = chart["result"] as? List<*> ?: return UsChart(emptyList(), emptyMap(), null)
        val entry = result.firstOrNull() as? Map<*, *>
            ?: return UsChart(emptyList(), emptyMap(), null)
        @Suppress("UNCHECKED_CAST")
        val entryMap = entry as Map<String, Any?>
        val meta = entryMap["meta"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val gotCcy = (meta["currency"]?.toString() ?: "").pyStrip().uppercase(Locale.ROOT)
        val wantCcy = expectedCurrency.pyStrip().uppercase(Locale.ROOT)
        if (gotCcy != wantCcy) {
            return UsChart(
                emptyList(), emptyMap(),
                "Yahoo returned currency ${gotCcy.ifEmpty { "unknown" }}, " +
                    "expected $wantCcy",
            )
        }
        val exchTz = exchangeTimezone(meta)
        var skipOnOrAfter: LocalDate? = null
        val ctp = meta["currentTradingPeriod"] as? Map<*, *>
        val reg = ctp?.get("regular") as? Map<*, *>
        val regStart = (reg?.get("start") as? BigDecimal)?.toLong()
        val regEnd = (reg?.get("end") as? BigDecimal)?.toLong()
        var regUsable = regStart != null && regEnd != null
        if (regUsable && nowUtc.epochSecond < regEnd!!) {
            skipOnOrAfter = Instant.ofEpochSecond(regStart!!)
                .atZone(exchTz).toLocalDate()
        }
        if (skipOnOrAfter == null && !regUsable) {
            val nowLocal = nowUtc.atZone(exchTz)
            skipOnOrAfter = if (nowLocal.toLocalTime().isBefore(LocalTime.of(16, 0))) {
                nowLocal.toLocalDate()
            } else {
                nowLocal.toLocalDate().plusDays(1)
            }
        }
        val yahooSplits = yahooSplits(entryMap, exchTz)
        val splits = yahooSplits.mapValues { (day, factor) ->
            maxOf(factor, recordedSplits[day] ?: 0.0)
        }
        val timestamps = entryMap["timestamp"] as? List<*> ?: emptyList<Any?>()
        val indicators = entryMap["indicators"] as? Map<*, *>
        val quote = (indicators?.get("quote") as? List<*>)?.firstOrNull() as? Map<*, *>
        val closes = quote?.get("close") as? List<*> ?: emptyList<Any?>()

        val byDate = LinkedHashMap<LocalDate, BigDecimal>()
        val nullGapBefore = HashMap<LocalDate, Boolean>()
        var sawNullSinceLast = false
        for ((ts, close) in timestamps.zip(closes)) {
            val epoch = (ts as? BigDecimal)?.toLong()
            if (epoch == null) {
                sawNullSinceLast = true
                continue
            }
            val date = Instant.ofEpochSecond(epoch).atZone(exchTz).toLocalDate()
            if (skipOnOrAfter != null && !date.isBefore(skipOnOrAfter)) continue
            val closeF = (close as? BigDecimal)?.toDouble()
            if (closeF == null || !closeF.isFinite() || closeF <= 0) {
                sawNullSinceLast = true
                continue
            }
            var unadjusted = closeF
            for ((exDate, factor) in splits) {
                if (date.isBefore(exDate)) unadjusted *= factor
            }
            if (!unadjusted.isFinite() || unadjusted <= 0) {
                sawNullSinceLast = true
                continue
            }
            if (date !in byDate) nullGapBefore[date] = sawNullSinceLast
            byDate[date] = formatUsPrice(unadjusted)
            sawNullSinceLast = false
        }
        val ordered = ArrayList<Triple<LocalDate, BigDecimal, BigDecimal?>>()
        var prev: BigDecimal? = null
        for (date in byDate.keys.sorted()) {
            val price = byDate.getValue(date)
            val prevClose = if (nullGapBefore[date] == true) null else prev
            ordered += Triple(date, price, prevClose)
            prev = price
        }
        return UsChart(ordered, yahooSplits, null)
    }

    internal fun exchangeTimezone(meta: Map<*, *>): ZoneId {
        val name = (meta["exchangeTimezoneName"]?.toString() ?: "").pyStrip()
        if (name.isNotEmpty()) {
            runCatching { ZoneId.of(name) }.getOrNull()?.let { return it }
        }
        return DEFAULT_US_TIMEZONE
    }

    /** events.splits: ex-date (exchange tz) -> units after / before. */
    internal fun yahooSplits(
        entry: Map<String, Any?>,
        tz: ZoneId,
    ): Map<LocalDate, Double> {
        val events = entry["events"] as? Map<*, *> ?: return emptyMap()
        val raw = events["splits"] as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<LocalDate, Double>()
        for (value in raw.values) {
            val split = value as? Map<*, *> ?: continue
            val ts = (split["date"] as? BigDecimal)?.toLong() ?: continue
            val num = (split["numerator"] as? BigDecimal)?.toDouble() ?: continue
            val den = (split["denominator"] as? BigDecimal)?.toDouble() ?: continue
            if (!num.isFinite() || !den.isFinite() || num <= 0 || den <= 0) continue
            val exDate = Instant.ofEpochSecond(ts).atZone(tz).toLocalDate()
            out[exDate] = (out[exDate] ?: 1.0) * num / den
        }
        return out
    }

    /** Valid positive (exchange date, close) pairs, IST by default. */
    fun iterYahooChartCloses(
        entry: Map<String, Any?>,
        tz: ZoneId = ZoneId.of("Asia/Kolkata"),
    ): List<Pair<LocalDate, Double>> {
        val timestamps = entry["timestamp"] as? List<*> ?: emptyList<Any?>()
        val indicators = entry["indicators"] as? Map<*, *>
        val quote = (indicators?.get("quote") as? List<*>)?.firstOrNull() as? Map<*, *>
        val closes = quote?.get("close") as? List<*> ?: emptyList<Any?>()
        val out = ArrayList<Pair<LocalDate, Double>>()
        for ((ts, close) in timestamps.zip(closes)) {
            val epoch = (ts as? BigDecimal)?.toLong() ?: continue
            val closeF = (close as? BigDecimal)?.toDouble() ?: continue
            if (!closeF.isFinite() || closeF <= 0) continue
            out += Instant.ofEpochSecond(epoch).atZone(tz).toLocalDate() to closeF
        }
        return out
    }
}

/** Benchmark payload reading + TRI-keep rule (benchmark.py). */
object BenchmarkFeed {
    const val TRI_SOURCE: String = "mfapi_nifty50_tri"
    const val PRICE_INDEX_SOURCE: String = "yahoo_nse"
    const val TRI_KEEP_DAYS: Long = 7
    const val NIFTY_CHART_URL: String =
        "https://query1.finance.yahoo.com/v8/finance/chart/%5ENSEI?range=10y&interval=1d"

    data class BenchmarkRows(
        val rows: List<Pair<LocalDate, String>>,
        val source: String,
    )

    /** mfapi NAV JSON first (TRI proxy), else Yahoo chart (price index). */
    fun parseBenchmarkPayload(payload: Map<String, Any?>): BenchmarkRows {
        val mfapiRows = HistoricalMf.parseMfapiNavRows(payload).map { (date, px) ->
            date to px.setScale(4, RoundingMode.HALF_EVEN).toPlainString()
        }
        if (mfapiRows.isNotEmpty()) return BenchmarkRows(mfapiRows, TRI_SOURCE)
        val chart = payload["chart"] as? Map<*, *>
        val result = chart?.get("result") as? List<*>
        val entry = result?.firstOrNull() as? Map<*, *>
        if (entry != null) {
            @Suppress("UNCHECKED_CAST")
            val yRows = YahooUs.iterYahooChartCloses(entry as Map<String, Any?>)
                .map { (date, closeF) ->
                    date to formatPyRound2(closeF)
                }
            if (yRows.isNotEmpty()) return BenchmarkRows(yRows, PRICE_INDEX_SOURCE)
        }
        return BenchmarkRows(emptyList(), "unknown")
    }

    /** Decimal(str(round(close, 2))): 25100.0 keeps one decimal. */
    internal fun formatPyRound2(closeF: Double): String {
        var text = YahooUs.pyRound(closeF, 2).toPlainString()
        if ("." in text) {
            text = text.trimEnd('0')
            if (text.endsWith(".")) text += "0"
        }
        return text
    }

    /**
     * The price index replaces TRI only when no TRI price is within
     * [TRI_KEEP_DAYS]: one failed download must not move the
     * comparison by more than a point and back the next day.
     */
    fun keepTriInsteadOfYahoo(newestTriDate: LocalDate?, today: LocalDate): Boolean =
        newestTriDate != null &&
            !newestTriDate.isBefore(today.minusDays(TRI_KEEP_DAYS))
}
