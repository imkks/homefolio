package com.homefolio.feeds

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
 * ISIN-first, symbol fallback, like the NSE path.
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

    /**
     * Parse BSE UDiFF CSV text. Throws when required columns are missing
     * (a layout change must fail loudly, not price nothing silently).
     * Rows with an unreadable ISIN, future date or non-positive close are
     * skipped and counted. [today] is injected for testability.
     */
    fun parseCsv(text: String, today: LocalDate): ParseResult<BseBhavcopyRow> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
        require(lines.hasNext()) { "BSE bhavcopy CSV is empty or missing header row." }
        val header = NseBhavcopyParser.splitCsv(lines.next()).map { it.trim() }
        val col = header.withIndex().associate { (i, name) -> name to i }
        val missing = REQUIRED.filter { it !in col }
        require(missing.isEmpty()) {
            "BSE bhavcopy CSV is missing required column(s): " +
                "${missing.joinToString(", ")}. BSE may have changed the file layout."
        }
        fun field(fields: List<String>, name: String): String =
            col[name]?.let { fields.getOrNull(it)?.trim().orEmpty() } ?: ""

        val items = ArrayList<BseBhavcopyRow>()
        var skipped = 0
        for (line in lines) {
            val f = NseBhavcopyParser.splitCsv(line)
            val isin = field(f, "ISIN").uppercase()
            val scrip = field(f, "FinInstrmId")
            val symbol = field(f, "TckrSymb").uppercase()
            val series = field(f, "SctySrs").uppercase()
            val name = field(f, "FinInstrmNm")
            val date = runCatching {
                LocalDate.parse(field(f, "TradDt").take(10))
            }.getOrNull()
            val close = field(f, "ClsPric").replace(",", "").toBigDecimalOrNull()
            var prev = field(f, "PrvsClsgPric").replace(",", "").toBigDecimalOrNull()
            if (prev != null && prev.signum() <= 0) prev = null
            if (validIsin(isin) == null || scrip.isEmpty() || date == null ||
                date.isAfter(today) || close == null || close.signum() <= 0
            ) {
                skipped++
                continue
            }
            items += BseBhavcopyRow(
                tradeDate = date,
                scripCode = scrip,
                isin = isin,
                symbol = symbol,
                name = name.ifEmpty { symbol },
                series = series,
                closePrice = close,
                prevClose = prev,
            )
        }
        return ParseResult(items, skipped)
    }
}
