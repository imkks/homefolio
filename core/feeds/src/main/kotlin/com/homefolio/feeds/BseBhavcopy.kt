package com.homefolio.feeds

import java.util.Locale

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * BSE UDiFF CM bhavcopy (bulk CSV, same layout family as NSE's).
 *
 * Port of the parser half of Chavanni `core/feeds/bse_bhavcopy.py`. The
 * sync policy is Chavanni's too and lives in the app layer: fetch only
 * when a held equity/ETF was not priced by the NSE bulk file (BSE-only
 * listings), so a portfolio fully covered by NSE makes zero BSE requests.
 * Chavanni's scrip→ISIN transition registry / price inference is not
 * ported (see docs/port-matrix-parts/D-feeds-lookthrough.md); matching is
 * ISIN only (a BSE ticker can be reused; the scrip code is not a symbol).
 */
data class BseBhavcopyRow(
    val tradeDate: LocalDate,
    val scripCode: String,
    val isin: String,
    val symbol: String,
    val name: String,
    val series: String,
    val closePrice: BigDecimal,
    val prevClose: BigDecimal?,
) {
    fun toPricePoint(fetchedAt: Instant): PricePoint =
        PricePoint(symbol, closePrice, tradeDate, fetchedAt, FeedSource.BSE_BHAVCOPY)
}

object BseBhavcopyParser {
    private val REQUIRED = listOf(
        "TradDt", "FinInstrmId", "ISIN", "TckrSymb", "SctySrs", "ClsPric", "PrvsClsgPric",
    )

    // isin_history.py `ISIN_RE`: shape only, no check digit at this layer.
    private val ISIN_SHAPE = Regex("""^[A-Z]{2}[A-Z0-9]{9}[A-Z0-9]$""")
    private val ISO_CALENDAR = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    // An 8-char basic date may carry a 2-char tail inside the oracle's
    // [:10] slice: date.fromisoformat("20261224T1") / ("2026W524ab")
    // both parse (the tail is read as a time separator + hour digit
    // and ignored for the date), while a 1-char tail is rejected.
    private val ISO_BASIC = Regex("""^(\d{4})(\d{2})(\d{2})(?:[\s\S]{2})?$""")
    private val ISO_WEEK = Regex("""^(\d{4})-W(\d{2})-(\d)$""")
    private val ISO_WEEK_BASIC = Regex("""^(\d{4})W(\d{2})(\d)(?:[\s\S]{2})?$""")
    private val ISO_WEEK_NO_DAY = Regex("""^(\d{4})-W(\d{2})$""")
    private val ISO_WEEK_BASIC_NO_DAY = Regex("""^(\d{4})W(\d{2})$""")

    private fun weekDate(year: Int, week: Int, day: Int): LocalDate? {
        if (year < 1 || week < 1 || day !in 1..7) return null
        val date = runCatching {
            LocalDate.of(year, 1, 4)
                .with(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR, week.toLong())
                .with(java.time.DayOfWeek.of(day))
        }.getOrNull() ?: return null
        val valid = date.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR) == year &&
            date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR) == week
        return if (valid) date else null
    }

    /** Python `date.fromisoformat` on the first 10 chars (bse_bhavcopy.py). */
    private fun fromIsoDate(text: String): LocalDate? {
        // fromisoformat is stricter than strptime %Y-%m-%d: month and
        // day must be two digits in the calendar form. It also accepts
        // the basic calendar form (20261224), extended and basic ISO
        // week dates (2026-W52-4 and 2026W524, both 2026-12-24) and
        // week dates without a weekday (2026-W52 / 2026W52, the
        // Monday 2026-12-21); a week 53 in a 52-week year is rejected.
        ISO_CALENDAR.matchEntire(text)?.let { match ->
            return runCatching {
                LocalDate.of(
                    match.groupValues[1].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[3].toInt(),
                )
            }.getOrNull()?.takeIf { it.year >= 1 }
        }
        ISO_BASIC.matchEntire(text)?.let { match ->
            return runCatching {
                LocalDate.of(
                    match.groupValues[1].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[3].toInt(),
                )
            }.getOrNull()?.takeIf { it.year >= 1 }
        }
        ISO_WEEK.matchEntire(text)?.let { match ->
            return weekDate(
                match.groupValues[1].toInt(),
                match.groupValues[2].toInt(),
                match.groupValues[3].toInt(),
            )
        }
        ISO_WEEK_BASIC.matchEntire(text)?.let { match ->
            return weekDate(
                match.groupValues[1].toInt(),
                match.groupValues[2].toInt(),
                match.groupValues[3].toInt(),
            )
        }
        ISO_WEEK_NO_DAY.matchEntire(text)?.let { match ->
            return weekDate(match.groupValues[1].toInt(), match.groupValues[2].toInt(), 1)
        }
        ISO_WEEK_BASIC_NO_DAY.matchEntire(text)?.let { match ->
            return weekDate(match.groupValues[1].toInt(), match.groupValues[2].toInt(), 1)
        }
        return null
    }

    /**
     * Parse BSE UDiFF CSV text, transliterated from Chavanni
     * `bse_bhavcopy.py:parse_bse_bhavcopy_csv`. Throws when the header
     * row or a required column is missing (a layout change must fail
     * loudly, not price nothing silently). Header names are matched
     * after stripping, last duplicate wins (the oracle's headers map).
     * A row is skipped and counted when its ISIN fails the shape check,
     * scrip/date/close is empty, the date does not parse or is after
     * [today] (injected for testability; the oracle uses today IST),
     * close or a non-empty prev_close is rejected by
     * `parse_event_decimal` (garbage/comma/exponent/>8dp/negative — a
     * garbage prev_close drops the whole row, it is not nulled), or
     * close is zero. A blank or zero prev_close is kept as null.
     * ISIN/symbol/series are stripped (Python `strip()` set, see
     * [pyStrip]) and uppercased.
     *
     * KNOWN DIVERGENCE (deliberate, see core/feeds README): an empty,
     * whitespace-only or missing (short-row) ISIN is skipped and
     * counted here. The oracle crashes the whole parse on it —
     * `clean_isin("")` returns None and `valid_isin_format(None)`
     * raises TypeError — and that crash is not replicated: one blank
     * ISIN must not lose every other row's price. Pinned by
     * `bse_empty_isin_known_divergence.input.csv` + test.
     */
    fun parseCsv(text: String, today: LocalDate): ParseResult<BseBhavcopyRow> {
        val records = csvRecords(text)
        require(records.isNotEmpty() && records[0].isNotEmpty()) {
            "BSE bhavcopy CSV is empty or missing header row."
        }
        val header = records[0]
        fun col(name: String): Int = header.indexOfLast { it.pyStrip() == name }
        val missing = REQUIRED.filter { col(it) < 0 }
        require(missing.isEmpty()) {
            "BSE bhavcopy CSV is missing required column(s): " +
                "${missing.joinToString(", ")}. " +
                "BSE may have changed the bhavcopy file layout."
        }
        fun field(row: List<String>, name: String): String {
            val index = col(name)
            return if (index >= 0) row.getOrNull(index)?.pyStrip().orEmpty() else ""
        }

        val items = ArrayList<BseBhavcopyRow>()
        var skipped = 0
        for (row in records.drop(1)) {
            if (row.isEmpty()) continue // DictReader skips blank rows
            val isin = field(row, "ISIN").uppercase(Locale.ROOT)
            val scrip = field(row, "FinInstrmId")
            val symbol = field(row, "TckrSymb").uppercase(Locale.ROOT)
            val series = field(row, "SctySrs").uppercase(Locale.ROOT)
            val name = field(row, "FinInstrmNm")
            val dateText = field(row, "TradDt")
            val closeText = field(row, "ClsPric")
            val prevText = field(row, "PrvsClsgPric")
            if (!ISIN_SHAPE.matches(isin) || scrip.isEmpty() ||
                dateText.isEmpty() || closeText.isEmpty()
            ) {
                skipped++
                continue
            }
            val date = fromIsoDate(dateText.take(10))
            if (date == null || date.isAfter(today)) {
                skipped++
                continue
            }
            val close = parseEventDecimalOrNull(closeText)
            var prevClose = if (prevText.isEmpty()) null else parseEventDecimalOrNull(prevText)
            if (close == null || (prevText.isNotEmpty() && prevClose == null)) {
                skipped++
                continue
            }
            if (close.signum() <= 0) {
                skipped++
                continue
            }
            if (prevClose != null && prevClose.signum() <= 0) prevClose = null
            items += BseBhavcopyRow(
                tradeDate = date,
                scripCode = scrip,
                isin = isin,
                symbol = symbol,
                name = name.ifEmpty { symbol },
                series = series,
                closePrice = close,
                prevClose = prevClose,
            )
        }
        return ParseResult(items, skipped)
    }
}

/**
 * Transliteration of Chavanni `bse_bhavcopy.py._is_bse_html_response`
 * (lines 458-465): BSE serves an HTTP 200 HTML soft-404 / SPA fallback
 * page for a missing bhavcopy file instead of a 404. Detection order is
 * Chavanni's: HTML content-type first, then the first 512 bytes decoded
 * utf-8-sig, left-stripped and lowercased, starting with a doctype/html
 * tag. Callers treat a hit exactly like a 404 (try the previous weekday).
 */
fun isBseHtmlResponse(contentType: String?, body: ByteArray): Boolean {
    val type = (contentType ?: "").lowercase(Locale.ROOT)
    if ("text/html" in type || "application/xhtml" in type) return true
    val head = body.copyOfRange(0, minOf(512, body.size))
        .toString(Charsets.UTF_8)
        .removePrefix("\uFEFF")
        .pyLstrip()
        .lowercase(Locale.ROOT)
    return head.startsWith("<!doctype html") || head.startsWith("<html")
}
