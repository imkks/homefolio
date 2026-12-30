package com.homefolio.feeds

import java.util.Locale

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * SBI TT buying USD->INR rates. Transliteration of Chavanni
 * `core/fx.py` (CSV parser + in-memory store lookup rules) and the
 * archive-replacement guards of `core/feeds/sbi_fx.py`.
 *
 * Lookup rules (oracle): USD->INR only; zero counts as missing;
 * same-day rows keep the last non-zero by (timestamp, row order); a
 * missing day carries back up to 7 calendar days; on one date
 * manual > synced SBI > bundled, across dates the most recent date
 * wins; tax lookup only carries back inside SBI's published span.
 *
 * NOT here: the bundled archive file itself (needs an app asset +
 * SHA pin decision), fx_rates persistence, manual-rate entry, and
 * any foreign-holdings wiring — Homefolio has no foreign vertical
 * yet. The download source is OFF by default after consent
 * ([FeedSource.SBI_FX]); the full public CSV is the same for
 * everyone and reveals no holding.
 */
data class FxRateLookup(
    val base: String,
    val quote: String,
    val requestedDate: LocalDate,
    val asOf: LocalDate,
    val rate: BigDecimal,
    val source: String,
    val sourceLabel: String,
    val sourceRef: String?,
    val carriedBackDays: Int,
)

object FxRates {
    val SUPPORTED_FX_BASES: Set<String> = setOf("USD")
    const val DEFAULT_QUOTE: String = "INR"
    const val MAX_FX_LOOKBACK_DAYS: Int = 7
    val MIN_FX_DATE: LocalDate = LocalDate.of(1900, 1, 1)
    const val SOURCE_SBI_TT_BUY: String = "sbi_tt_buy"
    const val SOURCE_SBI_BUNDLED: String = "sbi_tt_buy_bundled"
    const val SOURCE_MANUAL: String = "manual"
    const val SOURCE_IDENTITY: String = "identity"
    const val MAX_DOWNLOAD_BYTES: Int = 10 * 1024 * 1024

    private val SOURCE_LABELS = mapOf(
        SOURCE_MANUAL to "Entered by you",
        SOURCE_SBI_TT_BUY to "SBI TT buying rate",
        SOURCE_SBI_BUNDLED to "SBI TT buying rate (bundled copy)",
        SOURCE_IDENTITY to "Same currency",
    )

    fun sourceLabelFor(source: String): String = SOURCE_LABELS[source] ?: source

    /** Only an HTTPS link to the upstream SBI archive repo survives. */
    fun safeSbiSourceRef(ref: String?): String? {
        val text = (ref ?: "").pyStrip()
        return if (text.startsWith("https://github.com/sahilgupta/")) text else null
    }

    /** Last calendar day of the month immediately preceding [d]. */
    fun previousMonthEnd(d: LocalDate): LocalDate = d.withDayOfMonth(1).minusDays(1)

    private fun parseSbiDatetime(
        raw: String,
        lineNo: Int,
    ): Pair<LocalDate, Triple<Int, Int, Int>> {
        val text = raw.pyStrip()
        require(text.isNotEmpty()) { "SBI FX CSV line $lineNo: blank DATE." }
        val parts = text.pySplitWhitespace()
        require(parts.size in 1..2) { "SBI FX CSV line $lineNo: invalid DATE '$raw'." }
        val datePart = parts[0]
        val parsed = pythonIsoDateOrNull(datePart)
            ?: throw IllegalArgumentException(
                "SBI FX CSV line $lineNo: invalid DATE '$raw'.",
            )
        require(parsed.toString() == datePart) {
            "SBI FX CSV line $lineNo: non-ISO DATE '$raw'."
        }
        if (parts.size == 1) return parsed to Triple(0, 0, 0)
        val bits = parts[1].split(":")
        require(
            bits.size in 2..3 && bits.all { b ->
                b.isNotEmpty() && b.all { it.code < 128 && it.isDigit() }
            },
        ) { "SBI FX CSV line $lineNo: invalid time in DATE '$raw'." }
        val hh = bits[0].toInt()
        val mm = bits[1].toInt()
        val ss = if (bits.size == 3) bits[2].toInt() else 0
        require(hh in 0..23 && mm in 0..59 && ss in 0..59) {
            "SBI FX CSV line $lineNo: out-of-range time in DATE '$raw'."
        }
        return parsed to Triple(hh, mm, ss)
    }

    /** Blank or zero is missing (null); malformed/negative throws. */
    private fun parseSbiRate(raw: String, lineNo: Int): BigDecimal? {
        val text = raw.pyStrip()
        if (text.isEmpty()) return null
        val value = pythonDecimalOrNull(text)
            ?: throw IllegalArgumentException(
                "SBI FX CSV line $lineNo: invalid TT BUY rate '$raw'.",
            )
        require(value.signum() >= 0) {
            "SBI FX CSV line $lineNo: negative TT BUY rate '$raw'."
        }
        return if (value.signum() == 0) null else value
    }

    /**
     * Strict SBI_REFERENCE_RATES_USD.csv parse into
     * date -> (rate, sourceRef), sorted by date.
     */
    fun parseSbiUsdCsv(
        text: String,
        maxDate: LocalDate? = null,
    ): Map<LocalDate, Pair<BigDecimal, String?>> {
        require(text.isNotBlank()) { "SBI FX CSV is empty." }
        val records = try {
            csvRecords(text.removePrefix("\uFEFF"))
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("SBI FX CSV could not be parsed: ${e.message}", e)
        }
        require(records.isNotEmpty()) { "SBI FX CSV has no header row." }
        val header = records.first().map { it.pyStrip() }
        val expectedCols = header.size
        require("DATE" in header && "TT BUY" in header) {
            "SBI FX CSV is missing required DATE or TT BUY column."
        }
        val dateIdx = header.indexOf("DATE")
        val ttBuyIdx = header.indexOf("TT BUY")
        val pdfIdx = header.indexOf("PDF FILE").takeIf { it >= 0 }

        data class Best(
            val time: Triple<Int, Int, Int>,
            val lineNo: Int,
            val rate: BigDecimal,
            val ref: String?,
        )
        val best = HashMap<LocalDate, Best>()
        for ((offset, row) in records.drop(1).withIndex()) {
            val lineNo = offset + 2
            if (row.isEmpty() || row.all { it.pyStrip().isEmpty() }) continue
            require(row.size == expectedCols) {
                "SBI FX CSV line $lineNo: expected $expectedCols columns, got ${row.size}."
            }
            val (parsedDate, timeKey) = parseSbiDatetime(row[dateIdx], lineNo)
            if (maxDate != null && parsedDate.isAfter(maxDate)) {
                throw IllegalArgumentException(
                    "SBI FX CSV line $lineNo: future date $parsedDate " +
                        "is after $maxDate.",
                )
            }
            val rate = parseSbiRate(row[ttBuyIdx], lineNo) ?: continue
            val ref = pdfIdx?.let { safeSbiSourceRef(row[it]) }
            val prev = best[parsedDate]
            val prevKey = prev?.let {
                listOf(it.time.first, it.time.second, it.time.third, it.lineNo)
            }
            val key = listOf(timeKey.first, timeKey.second, timeKey.third, lineNo)
            val keyWins = prevKey == null || key.zip(prevKey)
                .firstOrNull { (a, b) -> a != b }
                ?.let { (a, b) -> a > b } ?: true
            if (prev == null || keyWins) {
                best[parsedDate] = Best(timeKey, lineNo, rate, ref)
            }
        }
        return best.entries.sortedBy { it.key }
            .associate { it.key to (it.value.rate to it.value.ref) }
    }

    /**
     * sbi_fx.py replacement guards: a downloaded archive shorter,
     * narrower, or missing dates vs the saved/bundled archive is
     * refused whole; saved rates stay. Throws with the oracle text.
     */
    fun validateArchiveReplacement(
        parsed: Map<LocalDate, Pair<BigDecimal, String?>>,
        savedDates: Set<LocalDate>,
        bundledDates: Set<LocalDate>,
    ) {
        require(parsed.isNotEmpty()) {
            "Downloaded SBI exchange-rate file contained no valid non-zero " +
                "USD rates; kept saved rates."
        }
        val newCount = parsed.size
        val newMin = parsed.keys.min()
        val newMax = parsed.keys.max()
        for ((label, refDates) in listOf(
            "saved database archive" to savedDates,
            "bundled archive" to bundledDates,
        )) {
            if (refDates.isEmpty()) continue
            val refCount = refDates.size
            val refMin = refDates.min()
            val refMax = refDates.max()
            if (newCount < refCount) {
                throw IllegalArgumentException(
                    "Downloaded SBI exchange-rate file is shorter than the $label " +
                        "($newCount days vs $refCount); kept saved rates. " +
                        "If upstream removed older rows, wait for an updated " +
                        "bundled copy or enter rates by hand.",
                )
            }
            if (newMin.isAfter(refMin) || newMax.isBefore(refMax)) {
                throw IllegalArgumentException(
                    "Downloaded SBI exchange-rate file covers a narrower date range " +
                        "($newMin to $newMax) than the $label " +
                        "($refMin to $refMax); kept saved rates.",
                )
            }
            val missing = (refDates - parsed.keys).sorted()
            if (missing.isNotEmpty()) {
                val sample = missing.take(3).joinToString(", ")
                val extra = if (missing.size > 3) " (+${missing.size - 3} more)" else ""
                throw IllegalArgumentException(
                    "Downloaded SBI exchange-rate file is missing ${missing.size} " +
                        "date(s) present in the $label ($sample$extra); kept saved " +
                        "rates. If upstream removed older rows, wait for an updated " +
                        "bundled copy or enter rates by hand.",
                )
            }
        }
    }
}

/** In-memory FX index: manual > synced SBI > bundled (fx.py FxRateStore). */
class FxRateStore(
    val quote: String = FxRates.DEFAULT_QUOTE,
    val manual: Map<String, Map<LocalDate, Pair<BigDecimal, String?>>> = emptyMap(),
    val sbi: Map<String, Map<LocalDate, Pair<BigDecimal, String?>>> = emptyMap(),
    val bundled: Map<String, Map<LocalDate, Pair<BigDecimal, String?>>> = emptyMap(),
) {
    private val published: Map<String, Pair<LocalDate, LocalDate>> = run {
        val out = HashMap<String, Pair<LocalDate, LocalDate>>()
        for (base in sbi.keys + bundled.keys) {
            val days = (sbi[base]?.keys ?: emptySet()) + (bundled[base]?.keys ?: emptySet())
            if (days.isNotEmpty()) out[base] = days.min() to days.max()
        }
        out
    }

    fun latestDate(base: String): LocalDate? {
        val clean = base.pyStrip().uppercase(Locale.ROOT)
        val dates = (manual[clean]?.keys ?: emptySet()) +
            (sbi[clean]?.keys ?: emptySet()) +
            (bundled[clean]?.keys ?: emptySet())
        return dates.maxOrNull()
    }

    fun firstPublishedDate(base: String): LocalDate? =
        published[base.pyStrip().uppercase(Locale.ROOT)]?.first

    /** Tax lookup: an earlier rate needs SBI's span to cover the day. */
    fun taxLookup(base: String, targetDate: LocalDate): FxRateLookup? {
        val found = lookup(base, targetDate) ?: return null
        if (found.asOf == targetDate) return found
        val span = published[found.base] ?: return null
        return if (!targetDate.isBefore(span.first) && !targetDate.isAfter(span.second)) {
            found
        } else {
            null
        }
    }

    fun lookup(
        base: String,
        targetDate: LocalDate,
        quote: String = FxRates.DEFAULT_QUOTE,
        maxLookbackDays: Int = FxRates.MAX_FX_LOOKBACK_DAYS,
    ): FxRateLookup? {
        val cleanBase = base.pyStrip().uppercase(Locale.ROOT)
        val cleanQuote = quote.pyStrip().uppercase(Locale.ROOT)
        if (cleanBase == cleanQuote) {
            return FxRateLookup(
                cleanBase, cleanQuote, targetDate, targetDate, BigDecimal.ONE,
                FxRates.SOURCE_IDENTITY,
                FxRates.sourceLabelFor(FxRates.SOURCE_IDENTITY), null, 0,
            )
        }
        if (cleanQuote != this.quote || cleanBase !in FxRates.SUPPORTED_FX_BASES) {
            return null
        }
        if (targetDate.isBefore(FxRates.MIN_FX_DATE)) return null
        val layers = listOf(
            FxRates.SOURCE_MANUAL to (manual[cleanBase] ?: emptyMap()),
            FxRates.SOURCE_SBI_TT_BUY to (sbi[cleanBase] ?: emptyMap()),
            FxRates.SOURCE_SBI_BUNDLED to (bundled[cleanBase] ?: emptyMap()),
        )
        for (delta in 0..maxLookbackDays) {
            val cand = targetDate.minusDays(delta.toLong())
            for ((source, map) in layers) {
                val hit = map[cand] ?: continue
                return FxRateLookup(
                    cleanBase, cleanQuote, targetDate, cand, hit.first, source,
                    FxRates.sourceLabelFor(source), hit.second, delta,
                )
            }
        }
        return null
    }

    companion object {
        /** Days between two dates, for callers mirroring carried-back. */
        fun carriedDays(requested: LocalDate, asOf: LocalDate): Long =
            ChronoUnit.DAYS.between(asOf, requested)
    }
}
