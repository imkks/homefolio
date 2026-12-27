package com.homefolio.feeds

import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.zip.ZipInputStream

data class ParseResult<T>(val items: List<T>, val skippedLines: Int)

// Case-insensitive: AMFI writes 06-Nov-2026, legacy bhavcopy 24-DEC-2026.
private val AMFI_DATE: DateTimeFormatter = DateTimeFormatterBuilder()
    .parseCaseInsensitive().appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH)
private val MFAPI_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
private val BHAV_DATE: DateTimeFormatter = AMFI_DATE

// ---------------------------------------------------------------- AMFI NAVAll

data class AmfiNav(
    val schemeCode: String,
    val isinGrowthOrPayout: String?,
    val isinReinvestment: String?,
    val schemeName: String,
    /** Present in the current 8-field layout; null in the legacy 6-field one. */
    val plan: String?,
    val option: String?,
    val nav: BigDecimal,
    val date: LocalDate,
    /** Rolling context from heading lines above the row. */
    val fundHouse: String?,
    val category: String?,
) {
    fun toPricePoint(fetchedAt: Instant): PricePoint =
        PricePoint(schemeCode, nav, date, fetchedAt, FeedSource.AMFI_NAV)
}

/**
 * AMFI NAVAll.txt: semicolon-delimited, heading lines (category / fund house)
 * interleaved with data rows. Two layouts exist in the wild and both are
 * accepted, keyed off the header line:
 *  - legacy 6 fields: Code;ISIN;ISIN;Name;NAV;Date
 *  - current 8 fields: Code;ISIN;ISIN;Name;Plan;Option;NAV;Date
 * Missing ISIN is a literal "-". NAV may be missing/"N.A." for some schemes:
 * those rows are skipped and counted, never turned into a zero price.
 * Verified live 25-Dec-2026 (file dated 24-Dec-2026): 8-field layout, CRLF,
 * blank lines contain a single space, stale rows keep years-old NAV dates
 * with empty Plan/Option. See docs/feeds-verification.md.
 */
object AmfiNavParser {
    fun parse(text: String): ParseResult<AmfiNav> {
        val items = ArrayList<AmfiNav>()
        var skipped = 0
        var fundHouse: String? = null
        var category: String? = null
        var fieldCount = 8 // current layout; corrected by the header line if seen

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (!line.contains(';')) {
                // Heading: "Open Ended Schemes(Equity Scheme - Large Cap Fund)"
                // or an AMC name. Key on "Schemes(" (verified live 24-Dec-2026
                // file), not any '(': an AMC name may contain parentheses.
                if (line.contains("Schemes(")) category = line else fundHouse = line
                continue
            }
            val parts = line.split(';').map { it.trim() }
            if (parts[0].equals("Scheme Code", ignoreCase = true)) {
                fieldCount = parts.size
                continue
            }
            if (parts.size != fieldCount || parts[0].isEmpty() || !parts[0].all { it.isDigit() }) {
                skipped++
                continue
            }
            val navText = parts[fieldCount - 2]
            val dateText = parts[fieldCount - 1]
            // Tolerate grouped NAVs ("1,234.5678") even though the live file
            // does not group; a comma must not silently drop the scheme.
            val nav = navText.replace(",", "").toBigDecimalOrNull()
            val date = runCatching { LocalDate.parse(dateText, AMFI_DATE) }.getOrNull()
            if (nav == null || nav.signum() <= 0 || date == null || parts[3].isEmpty()) {
                skipped++
                continue
            }
            items += AmfiNav(
                schemeCode = parts[0],
                isinGrowthOrPayout = parts[1].takeUnless { it == "-" || it.isEmpty() },
                isinReinvestment = parts[2].takeUnless { it == "-" || it.isEmpty() },
                schemeName = parts[3],
                // Live file: stale/defunct rows carry EMPTY Plan/Option
                // ("Name;;;14.9782;24-Apr-2020"), not "-". Unknown = null.
                plan = if (fieldCount == 8) parts[4].takeUnless { it == "-" || it.isEmpty() } else null,
                option = if (fieldCount == 8) parts[5].takeUnless { it == "-" || it.isEmpty() } else null,
                nav = nav,
                date = date,
                fundHouse = fundHouse,
                category = category,
            )
        }
        return ParseResult(items, skipped)
    }
}

// ------------------------------------------------------------------- mfapi.in

data class MfApiHistory(
    val schemeCode: String,
    val schemeName: String,
    val fundHouse: String?,
    val schemeType: String?,
    val schemeCategory: String?,
    val isinGrowth: String?,
    val isinDivReinvestment: String?,
    /** Newest first, as served. NAV strings parsed to BigDecimal; dates dd-MM-yyyy. */
    val navs: List<NavOnDate>,
) {
    fun toPricePoints(fetchedAt: Instant): List<PricePoint> =
        navs.map { PricePoint(schemeCode, it.nav, it.date, fetchedAt, FeedSource.MFAPI_HISTORY) }
}

data class NavOnDate(val date: LocalDate, val nav: BigDecimal)

/** mfapi.in GET /mf/{scheme_code}: {meta:{...}, data:[{date,nav}], status}. */
object MfApiParser {
    fun parse(text: String): MfApiHistory {
        val root = MiniJson.parse(text).asJsonObject("root")
        val status = root.optString("status")
        require(status == null || status == "SUCCESS") { "mfapi status=$status" }
        val meta = root["meta"].asJsonObject("meta")
        val code = when (val v = meta["scheme_code"]) {
            is BigDecimal -> v.toBigInteger().toString()
            is String -> v
            else -> throw IllegalArgumentException("Missing meta.scheme_code")
        }
        var skipped = 0
        val navs = root["data"].asJsonArray("data").mapNotNull { entry ->
            val o = entry.asJsonObject("data[]")
            val date = runCatching { LocalDate.parse(o.reqString("date"), MFAPI_DATE) }.getOrNull()
            // Live API serves nav as a string ("212.19830"); tolerate a JSON
            // number too so a type flip upstream does not break history.
            val nav = when (val v = o["nav"]) {
                is String -> v.toBigDecimalOrNull()
                is BigDecimal -> v
                else -> null
            }
            if (date == null || nav == null || nav.signum() <= 0) {
                skipped++
                null
            } else {
                NavOnDate(date, nav)
            }
        }
        // skipped rows are dropped, not zero-filled; count is not surfaced
        // because a history with a few bad rows is still usable.
        // Empty string means unknown, exactly like JSON null (unknown=null).
        fun opt(field: String): String? = meta.optString(field)?.trim()?.ifEmpty { null }
        return MfApiHistory(
            schemeCode = code,
            schemeName = meta.reqString("scheme_name"),
            fundHouse = opt("fund_house"),
            schemeType = opt("scheme_type"),
            schemeCategory = opt("scheme_category"),
            isinGrowth = opt("isin_growth"),
            isinDivReinvestment = opt("isin_div_reinvestment"),
            navs = navs,
        )
    }
}

// --------------------------------------------------------------- NSE bhavcopy

data class BhavcopyRow(
    val symbol: String,
    val series: String,
    val date: LocalDate,
    val open: BigDecimal?,
    val high: BigDecimal?,
    val low: BigDecimal?,
    val close: BigDecimal,
    val prevClose: BigDecimal?,
    val volume: Long?,
    val isin: String?,
) {
    fun toPricePoint(fetchedAt: Instant): PricePoint =
        PricePoint(symbol, close, date, fetchedAt, FeedSource.NSE_BHAVCOPY)
}

/**
 * NSE end-of-day bhavcopy CSV, header-driven so all three layouts parse:
 *  - UDiFF (current, since Jul 2024): TradDt,TckrSymb,SctySrs,OpnPric,HghPric,
 *    LwPric,ClsPric,PrvsClsgPric,TtlTradgVol,ISIN,... (zip of one CSV)
 *  - legacy cm bhav: SYMBOL,SERIES,OPEN,HIGH,LOW,CLOSE,...,TIMESTAMP
 *  - full bhavdata:  SYMBOL,SERIES,DATE1,PREV_CLOSE,OPEN_PRICE,...,CLOSE_PRICE
 * Trust the row's own date, never the file name: for a holiday NSE's archive
 * may re-serve the previous session's file.
 */
object NseBhavcopyParser {
    fun parseCsv(text: String): ParseResult<BhavcopyRow> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) return ParseResult(emptyList(), 0)
        val header = splitCsv(lines.next()).map { it.trim().uppercase(Locale.ROOT) }
        fun col(vararg names: String): Int =
            names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } }
                ?: throw IllegalArgumentException("Bhavcopy missing column ${names.toList()}; header=$header")

        val cSymbol = col("TCKRSYMB", "SYMBOL")
        val cSeries = col("SCTYSRS", "SERIES")
        val cDate = col("TRADDT", "DATE1", "TIMESTAMP")
        val cOpen = col("OPNPRIC", "OPEN_PRICE", "OPEN")
        val cHigh = col("HGHPRIC", "HIGH_PRICE", "HIGH")
        val cLow = col("LWPRIC", "LOW_PRICE", "LOW")
        val cClose = col("CLSPRIC", "CLOSE_PRICE", "CLOSE")
        val cPrev = col("PRVSCLSGPRIC", "PREV_CLOSE", "PREVCLOSE")
        val cVol = runCatching { col("TTLTRADGVOL", "TTL_TRD_QNTY", "TOTTRDQTY") }.getOrNull()
        val cIsin = header.indexOf("ISIN").takeIf { it >= 0 }

        val items = ArrayList<BhavcopyRow>()
        var skipped = 0
        for (line in lines) {
            val f = splitCsv(line).map { it.trim() }
            if (f.size < header.size) { skipped++; continue }
            val close = f[cClose].toBigDecimalOrNull()
            val date = parseBhavDate(f[cDate])
            if (close == null || close.signum() <= 0 || date == null || f[cSymbol].isEmpty()) {
                skipped++
                continue
            }
            items += BhavcopyRow(
                symbol = f[cSymbol],
                series = f[cSeries],
                date = date,
                open = f[cOpen].toBigDecimalOrNull(),
                high = f[cHigh].toBigDecimalOrNull(),
                low = f[cLow].toBigDecimalOrNull(),
                close = close,
                prevClose = f[cPrev].toBigDecimalOrNull(),
                // Live UDiFF volume is an integer; tolerate "12345.00" too.
                volume = cVol?.let { f[it].toLongOrNull() ?: f[it].toBigDecimalOrNull()?.toLong() },
                isin = cIsin?.let { f[it].ifEmpty { null } },
            )
        }
        return ParseResult(items, skipped)
    }

    /**
     * UDiFF ships as a zip containing one CSV; unzip in-memory, no temp
     * files. Decompressed size is capped: the transport caps the
     * compressed body, but a zip bomb expands far past that (the live
     * CSV is well under 1 MB; 32 MB is generous headroom).
     */
    fun parseZip(
        bytes: ByteArray,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
    ): ParseResult<BhavcopyRow> {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".csv", ignoreCase = true)) {
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = zip.read(buf)
                        if (read < 0) break
                        total += read
                        require(total <= maxUncompressedBytes) {
                            "Bhavcopy CSV exceeds $maxUncompressedBytes uncompressed bytes"
                        }
                        out.write(buf, 0, read)
                    }
                    return parseCsv(out.toByteArray().toString(Charsets.UTF_8))
                }
                entry = zip.nextEntry
            }
        }
        throw IllegalArgumentException("No .csv entry in bhavcopy zip")
    }

    const val MAX_UNCOMPRESSED_BYTES: Long = 32L * 1024 * 1024

    /**
     * Normal equity rows only. Live file (24-Dec-2026) carries the same
     * symbol in several series (e.g. RELIANCE in BL and EQ with different
     * closes), so price points must be built from a filtered series, never
     * from all rows keyed by symbol.
     */
    fun equities(rows: List<BhavcopyRow>): List<BhavcopyRow> =
        rows.filter { it.series == "EQ" }

    /** Sovereign Gold Bond tranches trade in series GB (SGBJUN28, ...). */
    fun sovereignGoldBonds(rows: List<BhavcopyRow>): List<BhavcopyRow> =
        rows.filter { it.series == "GB" }

    private fun parseBhavDate(text: String): LocalDate? =
        runCatching { LocalDate.parse(text) }.getOrNull() // UDiFF TradDt is ISO yyyy-MM-dd
            ?: runCatching { LocalDate.parse(text, BHAV_DATE) }.getOrNull()

    /** Minimal CSV split honouring double-quoted fields. */
    internal fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"'); i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}

// ------------------------------------------------------------- Yahoo fallback

data class YahooChart(
    val symbol: String,
    val currency: String?,
    val exchangeTimezone: String?,
    /** (date in exchange timezone, close). Null closes (holidays) dropped. */
    val closes: List<NavOnDate>,
    val adjustedCloses: List<NavOnDate>,
) {
    fun toPricePoints(fetchedAt: Instant): List<PricePoint> =
        closes.map { PricePoint(symbol, it.nav, it.date, fetchedAt, FeedSource.YAHOO_CHART) }
}

/**
 * Yahoo chart API (undocumented fallback): chart.result[0] with parallel
 * timestamp[] and indicators.quote[0].close[] arrays; meta carries symbol,
 * currency, exchangeTimezoneName. chart.error is non-null on bad symbols.
 */
object YahooChartParser {
    fun parse(text: String): YahooChart {
        val chart = MiniJson.parse(text).asJsonObject("root")["chart"].asJsonObject("chart")
        chart["error"]?.let { err ->
            val desc = (err as? Map<*, *>)?.get("description") ?: err.toString()
            throw IllegalArgumentException("Yahoo chart error: $desc")
        }
        val result = chart["result"].asJsonArray("chart.result")
            .firstOrNull()?.asJsonObject("chart.result[0]")
            ?: throw IllegalArgumentException("Yahoo chart: empty result")
        val meta = result["meta"]?.asJsonObject("meta") ?: emptyMap()
        val tz = meta.optString("exchangeTimezoneName")
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: ZoneId.of("Asia/Kolkata")
        val timestamps = result["timestamp"]?.asJsonArray("timestamp") ?: emptyList()
        val indicators = result["indicators"]?.asJsonObject("indicators") ?: emptyMap()
        val quote = indicators["quote"]?.asJsonArray("indicators.quote")
            ?.firstOrNull()?.asJsonObject("indicators.quote[0]") ?: emptyMap()
        val adj = indicators["adjclose"]?.asJsonArray("indicators.adjclose")
            ?.firstOrNull()?.asJsonObject("indicators.adjclose[0]") ?: emptyMap()

        fun series(values: List<Any?>?): List<NavOnDate> {
            if (values == null) return emptyList()
            require(values.size == timestamps.size) {
                "Yahoo series length ${values.size} != timestamp length ${timestamps.size}"
            }
            return timestamps.zip(values).mapNotNull { (ts, v) ->
                val epoch = (ts as? BigDecimal)?.toLong() ?: return@mapNotNull null
                val price = v as? BigDecimal ?: return@mapNotNull null // null close = non-trading day
                if (price.signum() <= 0) return@mapNotNull null
                NavOnDate(Instant.ofEpochSecond(epoch).atZone(tz).toLocalDate(), price)
            }
        }

        return YahooChart(
            symbol = meta.optString("symbol") ?: "",
            currency = meta.optString("currency"),
            exchangeTimezone = meta.optString("exchangeTimezoneName"),
            closes = series(quote["close"]?.asJsonArray("quote.close")),
            adjustedCloses = series(adj["adjclose"]?.asJsonArray("adjclose.adjclose")),
        )
    }
}
