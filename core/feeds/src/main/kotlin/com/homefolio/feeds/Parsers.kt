package com.homefolio.feeds

import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream

data class ParseResult<T>(val items: List<T>, val skippedLines: Int)

private val MFAPI_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)

/** Chavanni `clock.today_ist()`: today's business date in India. */
internal fun todayIst(): LocalDate = LocalDate.now(ZoneId.of("Asia/Kolkata"))

/**
 * Python `str.strip()` / `str.lstrip()` whitespace (the oracle's
 * `str.isspace()` set, 29 chars). Kotlin/Java `trim()` is NOT this
 * set: it misses U+0085, U+00A0, U+2007 and U+202F, all of which the
 * oracle strips from NSE/BSE fields, BSE headers, the BSE HTML sniff
 * and AMFI lines/fields. Every oracle `.strip()` in the price parsers
 * goes through [pyStrip]/[pyLstrip], never `trim()`.
 */
internal val PY_WHITESPACE: Set<Char> = setOf(
    '\t', '\n', '\u000B', '\u000C', '\r', '\u001C', '\u001D', '\u001E',
    '\u001F', ' ', '\u0085', '\u00A0', '\u1680',
    '\u2000', '\u2001', '\u2002', '\u2003', '\u2004', '\u2005', '\u2006',
    '\u2007', '\u2008', '\u2009', '\u200A', '\u2028', '\u2029',
    '\u202F', '\u205F', '\u3000',
)

internal fun String.pyStrip(): String = trim { it in PY_WHITESPACE }

internal fun String.pyLstrip(): String = trimStart { it in PY_WHITESPACE }

/**
 * Python `" ".join(text.split())`: split on runs of [PY_WHITESPACE]
 * (Java regex `\s` is ASCII-only and misses U+00A0/U+202F/etc.),
 * drop empties, join with single spaces.
 */
internal fun String.pyCollapseWhitespace(): String {
    val out = StringBuilder()
    var inWord = false
    for (c in this) {
        if (c in PY_WHITESPACE) {
            inWord = false
        } else {
            if (!inWord && out.isNotEmpty()) out.append(' ')
            out.append(c)
            inWord = true
        }
    }
    return out.toString()
}

/** Python `re.split(r"\s+", text)` tokens (empties dropped by caller use). */
internal fun String.pySplitWhitespace(): List<String> =
    pyCollapseWhitespace().let { if (it.isEmpty()) emptyList() else it.split(' ') }

/** Python `str.splitlines()` line boundaries (AMFI `parse_nav_all`). */
private val PY_LINE_BOUNDARIES: Set<Char> = setOf(
    '\n', '\r', '\u000B', '\u000C', '\u001C', '\u001D', '\u001E',
    '\u0085', '\u2028', '\u2029',
)

/**
 * Python `str.splitlines()`: splits on every [PY_LINE_BOUNDARIES]
 * char (`\r\n` counts as one boundary), unlike Kotlin `lines()`
 * which knows only `\r\n`/`\n`/`\r`. A trailing boundary does not
 * yield a final empty line; `""` yields no lines.
 */
internal fun String.pySplitLines(): List<String> {
    val lines = ArrayList<String>()
    var start = 0
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c in PY_LINE_BOUNDARIES) {
            lines += substring(start, i)
            i += if (c == '\r' && i + 1 < length && this[i + 1] == '\n') 2 else 1
            start = i
        } else {
            i++
        }
    }
    if (start < length) lines += substring(start)
    return lines
}

private val MONTHS = listOf(
    "JAN", "FEB", "MAR", "APR", "MAY", "JUN",
    "JUL", "AUG", "SEP", "OCT", "NOV", "DEC",
)
private val DAY_MON_YEAR = Regex("""^(\d{1,2})-([A-Za-z]{3})-(\d{4})$""")
private val ISO_YMD = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")

/**
 * Transliteration of Chavanni `datetime.strptime(text, "%d-%b-%Y")`
 * (amfi.py `_nav_date`, nse_bhavcopy.py legacy dates): 1-2 digit day,
 * 3-letter English month in any case, 4-digit year, real calendar date
 * only (31-Feb is rejected, never rolled to 28-Feb).
 */
internal fun parseDayMonYear(text: String): LocalDate? {
    val match = DAY_MON_YEAR.matchEntire(text) ?: return null
    val month = MONTHS.indexOf(match.groupValues[2].uppercase(Locale.ROOT))
    if (month < 0) return null
    return runCatching {
        LocalDate.of(match.groupValues[3].toInt(), month + 1, match.groupValues[1].toInt())
    }.getOrNull()?.takeIf { it.year >= 1 }
}

/** Transliteration of `datetime.strptime(text, "%Y-%m-%d")` (NSE UDiFF). */
internal fun parseIsoYmd(text: String): LocalDate? {
    val match = ISO_YMD.matchEntire(text) ?: return null
    return runCatching {
        LocalDate.of(
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
            match.groupValues[3].toInt(),
        )
    }.getOrNull()?.takeIf { it.year >= 1 }
}

private val PLAIN_DECIMAL = Regex("""^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)$""")
private val EXPONENT_DECIMAL = Regex("""^[+-]?[0-9_.]+[eE][+-]?[0-9_]+$""")
private val NON_FINITE_DECIMAL = Regex("""^[+-]?(?:s?nan[0-9]*|inf(?:inity)?)$""", RegexOption.IGNORE_CASE)

/**
 * Transliteration of Chavanni `ledger/mutations.py:parse_event_decimal`
 * (stored=null), the decimal parser every price feed routes through
 * (amfi.py NAV, nse_bhavcopy.py close/prev_close, bse_bhavcopy.py
 * close/prev_close). Returns null exactly where the oracle raises
 * ValueError, which each feed parser turns into "drop the whole row":
 * commas (grouped "1,234.50"), exponents ("1.25E2"), more than 8
 * decimal places, more than 15 integer digits, underscores, inner
 * spaces, non-ASCII digits, non-finite words and negatives are all
 * rejected. Zero is returned as [BigDecimal.ZERO]; callers drop a zero
 * NAV/close and null a zero prev_close, as the oracle does.
 */
internal fun parseEventDecimalOrNull(text: String): BigDecimal? {
    val trimmed = text.pyStrip()
    if (trimmed.isEmpty()) return null
    if (',' in trimmed) return null
    if (NON_FINITE_DECIMAL.matches(trimmed)) return null
    if (trimmed.any { it in PY_WHITESPACE }) return null
    if (EXPONENT_DECIMAL.matches(trimmed)) return null
    if ('_' in trimmed) return null
    if (trimmed.any { it.code > 127 }) return null
    if (!PLAIN_DECIMAL.matches(trimmed)) return null
    val unsigned = trimmed.trimStart('+', '-')
    val intPart = unsigned.substringBefore('.')
    val fracPart = unsigned.substringAfter('.', "")
    if (intPart.length > 15) return null
    val value = trimmed.toBigDecimalOrNull() ?: return null
    if (value.signum() < 0) return null
    if (fracPart.length > 8) return null
    return if (value.signum() == 0) BigDecimal.ZERO else value
}

/** Python `csv.field_size_limit()` default: max parsed field length. */
internal const val CSV_FIELD_SIZE_LIMIT: Int = 131072

/**
 * CSV records as Python's `csv` module (default dialect, strict=False)
 * reads them for `csv.DictReader` in the Chavanni bhavcopy parsers:
 * a quote is special only at a field start, `""` inside a quoted field
 * is a literal quote, quoted fields may contain commas and newlines,
 * characters after a closing quote are appended literally, and a blank
 * line yields an empty record (DictReader then skips it). A trailing
 * newline does not yield an extra record. A parsed field longer than
 * [CSV_FIELD_SIZE_LIMIT] throws, exactly where the oracle's csv module
 * raises `_csv.Error: field larger than field limit (131072)` — the
 * whole parse fails, the row is not dropped (131072 itself is fine).
 */
internal fun csvRecords(text: String, strict: Boolean = false): List<List<String>> {
    val records = ArrayList<List<String>>()
    var record = ArrayList<String>()
    val field = StringBuilder()
    var inQuotes = false
    var fieldStarted = false
    var recordStarted = false
    var i = 0
    var fieldCodePoints = 0
    fun endField() {
        record += field.toString()
        field.clear()
        fieldCodePoints = 0
        fieldStarted = false
    }
    fun endRecord() {
        if (recordStarted) {
            endField()
            records.add(record)
            record = ArrayList()
            recordStarted = false
        } else {
            records.add(emptyList())
        }
    }
    fun appendField(c: Char) {
        field.append(c)
        // Python counts code points, not UTF-16 units: a surrogate
        // pair is one character against the limit.
        if (!c.isLowSurrogate()) fieldCodePoints++
        require(fieldCodePoints <= CSV_FIELD_SIZE_LIMIT) {
            "field larger than field limit ($CSV_FIELD_SIZE_LIMIT)"
        }
    }
    while (i < text.length) {
        val c = text[i]
        // Python csv raises on NUL in both modes ("line contains NUL").
        require(c != '\u0000') { "line contains NUL" }
        when {
            inQuotes && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                appendField('"')
                i++
            }
            inQuotes && c == '"' -> inQuotes = false
            inQuotes -> appendField(c)
            c == '"' && !fieldStarted -> {
                inQuotes = true
                fieldStarted = true
                recordStarted = true
            }
            c == ',' -> {
                recordStarted = true
                endField()
            }
            c == '\r' || c == '\n' -> {
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                endRecord()
            }
            else -> {
                appendField(c)
                fieldStarted = true
                recordStarted = true
            }
        }
        i++
    }
    // csv.reader(strict=True): an unterminated quoted field is
    // "unexpected end of data", not a silently accepted last field.
    require(!strict || !inQuotes) { "unexpected end of data" }
    if (recordStarted) endRecord()
    return records
}


/**
 * Streaming twin of [csvRecords] for large payloads (FundCosts):
 * one record at a time from a [java.io.Reader], same dialect and
 * field-size limit, so neither the unpacked bytes, the full text,
 * nor every record is retained at once. [next] returns null at EOF;
 * a blank line yields an empty record, a trailing newline none.
 */
internal class CsvRecordReader(
    private val reader: java.io.Reader,
    private val strict: Boolean = false,
) {
    private var pushback: Int = EMPTY
    private var eof = false

    private fun readChar(): Int {
        if (pushback != EMPTY) {
            val c = pushback
            pushback = EMPTY
            return c
        }
        if (eof) return -1
        val c = reader.read()
        if (c < 0) eof = true
        return c
    }

    fun next(): List<String>? {
        val record = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var fieldStarted = false
        var recordStarted = false
        var fieldCodePoints = 0
        fun appendField(c: Char) {
            field.append(c)
            if (!c.isLowSurrogate()) fieldCodePoints++
            require(fieldCodePoints <= CSV_FIELD_SIZE_LIMIT) {
                "field larger than field limit ($CSV_FIELD_SIZE_LIMIT)"
            }
        }
        fun endField() {
            record += field.toString()
            field.clear()
            fieldCodePoints = 0
            fieldStarted = false
        }
        while (true) {
            val ci = readChar()
            if (ci < 0) {
                require(!strict || !inQuotes) { "unexpected end of data" }
                if (!recordStarted) return null
                endField()
                return record
            }
            val c = ci.toChar()
            require(c != '\u0000') { "line contains NUL" }
            when {
                inQuotes && c == '"' -> {
                    val next = readChar()
                    if (next == '"'.code) {
                        appendField('"')
                    } else {
                        inQuotes = false
                        if (next >= 0) pushback = next
                    }
                }
                inQuotes -> appendField(c)
                c == '"' && !fieldStarted -> {
                    inQuotes = true
                    fieldStarted = true
                    recordStarted = true
                }
                c == ',' -> {
                    recordStarted = true
                    endField()
                }
                c == '\r' || c == '\n' -> {
                    if (c == '\r') {
                        val next = readChar()
                        if (next >= 0 && next != '\n'.code) pushback = next
                    }
                    if (!recordStarted) return emptyList()
                    endField()
                    return record
                }
                else -> {
                    appendField(c)
                    fieldStarted = true
                    recordStarted = true
                }
            }
        }
    }

    private companion object { const val EMPTY: Int = -2 }
}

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
 * AMFI NAVAll.txt, transliterated line-by-line from Chavanni
 * `core/feeds/amfi.py:parse_nav_all` (+ `_fund_houses`, `_is_whole_row`,
 * `_heading_category`) @ 82c60bf. Semicolon-delimited, heading lines
 * (category / fund house) interleaved with data rows; the layout is
 * decided per row, never from the header line, so a mixed file and a
 * headerless legacy file both parse:
 *  - legacy 6 fields: Code;ISIN;ISIN;Name;NAV;Date
 *  - current 8 fields: Code;ISIN;ISIN;Name;Plan;Option;NAV;Date
 * A row is whole only with 6/8 fields, a numeric code first and a real
 * date last. Every other line is a heading: a recognised fund-house
 * name sets the AMC, anything else is read as a category heading and
 * an unreadable one (damaged heading, the header line itself, an HTML
 * maintenance page) clears the category, so funds below it never get
 * the previous heading's category. Missing ISIN is a literal "-"; a
 * row with both ISINs missing is dropped, as is a row whose NAV is
 * missing/"N.A."/zero or rejected by `parse_event_decimal` (grouped
 * "1,234.5678", exponent and >8-decimal NAVs included), and a row
 * dated after today IST. Skipped whole rows are counted, never turned
 * into a zero price. Lines split on Python `splitlines()` boundaries
 * (\f, \v, U+2028, U+0085, …) and strip with the Python set.
 *
 * Representation differences from the oracle row, kept deliberately:
 * [AmfiNav.schemeName] is the raw Name column (Chavanni appends
 * Plan/Option to the name) with raw [AmfiNav.plan]/[AmfiNav.option]
 * alongside, and [AmfiNav.category] is the full raw heading line
 * (Chavanni stores parsed category/sub-category). The differential
 * harness pins both representations.
 * Verified live 25-Dec-2026 (file dated 24-Dec-2026): 8-field layout,
 * CRLF, blank lines contain a single space, stale rows keep years-old
 * NAV dates with empty Plan/Option. See docs/feeds-verification.md.
 */
object AmfiNavParser {
    // amfi.py:47-52
    private val VALID_HEADING = Regex(
        """^(?:Open Ended Schemes|Close Ended Schemes|Interval Fund Schemes)\(([^;]*)\)$""",
        RegexOption.IGNORE_CASE,
    )
    private val UNREADABLE = Regex("[\\u0000-\\u0008\\u000E-\\u001F\\uFFFD]")

    /** amfi.py `_is_whole_row`: 6/8 columns, numeric code first, date last. */
    private fun isWholeRow(parts: List<String>): Boolean =
        parts.size in listOf(6, 8) &&
            parts[0].isNotEmpty() && parts[0].all { it.isDigit() } &&
            parseDayMonYear(parts.last()) != null

    /**
     * amfi.py `_fund_houses`: the lines that are a fund house's name.
     * Every one says "Mutual Fund" and no heading does. What is left of
     * a damaged heading can run into the name below it ("OpAlpha Mutual
     * Fund"); most houses are listed under many headings and the first
     * seven characters of an ISIN are the house's own code, so a name
     * seen only once is taken as damaged when it ends with another
     * house's name, or when the funds below it have another house's
     * code.
     */
    private fun fundHouses(lines: List<String>): Set<String> {
        val times = HashMap<String, Int>()
        val codes = HashMap<String, MutableSet<String>>()
        var house: String? = null
        for (line in lines) {
            val parts = line.split(';').map { it.pyStrip() }
            if (isWholeRow(parts)) {
                house?.let { current ->
                    codes.getOrPut(current) { HashSet() } +=
                        parts.subList(1, 3).filter { it.length == 12 }.map { it.take(7) }
                }
                continue
            }
            val low = line.lowercase(Locale.ROOT)
            val isName = parts.size == 1 &&
                "mutual fund" in low &&
                "scheme" !in low &&
                !low.startsWith("open") && !low.startsWith("close") &&
                !low.startsWith("interval") &&
                !UNREADABLE.containsMatchIn(line)
            house = if (isName) line else null
            if (isName) times[line] = (times[line] ?: 0) + 1
        }
        return times.keys.filter { name ->
            (times[name] ?: 0) > 1 || times.keys.none { other ->
                name != other && (
                    name.endsWith(other) ||
                        codes[name].orEmpty().intersect(codes[other].orEmpty()).isNotEmpty()
                    )
            }
        }.toSet()
    }

    fun parse(text: String, today: LocalDate = todayIst()): ParseResult<AmfiNav> {
        val items = ArrayList<AmfiNav>()
        var skipped = 0
        var fundHouse: String? = null
        var category: String? = null
        // amfi.py:128 splitlines() + strip(): \f/\v/U+2028/U+0085
        // etc. are line boundaries, not field content.
        val lines = text.pySplitLines().map { it.pyStrip() }.filter { it.isNotEmpty() }
        val houses = fundHouses(lines)

        for (line in lines) {
            val parts = line.split(';').map { it.pyStrip() }
            if (!isWholeRow(parts)) {
                if (line in houses) {
                    fundHouse = line
                } else {
                    // amfi.py `_heading_category`: an unreadable heading
                    // clears the category (raw heading line is kept as
                    // the representation of a readable one).
                    category = if (VALID_HEADING.matches(line)) line else null
                }
                continue
            }
            val isinGrowth = parts[1].takeUnless { it.isEmpty() || it == "-" }
            val isinReinvest = parts[2].takeUnless { it.isEmpty() || it == "-" }
            if (isinGrowth == null && isinReinvest == null) {
                skipped++
                continue
            }
            val navText = if (parts.size == 8) parts[6] else parts[4]
            val nav = parseEventDecimalOrNull(navText)
            if (nav == null || nav.signum() <= 0) {
                skipped++
                continue
            }
            val date = parseDayMonYear(parts.last())!!
            if (date.isAfter(today)) {
                skipped++
                continue
            }
            items += AmfiNav(
                schemeCode = parts[0],
                isinGrowthOrPayout = isinGrowth,
                isinReinvestment = isinReinvest,
                schemeName = parts[3],
                // Live file: stale/defunct rows carry EMPTY Plan/Option
                // ("Name;;;14.9782;24-Apr-2020"), not "-". Unknown = null.
                plan = if (parts.size == 8) {
                    parts[4].takeUnless { it == "-" || it.isEmpty() }
                } else {
                    null
                },
                option = if (parts.size == 8) {
                    parts[5].takeUnless { it == "-" || it.isEmpty() }
                } else {
                    null
                },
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
            val date = runCatching { LocalDate.parse(o.reqString("date"), MFAPI_DATE) }
                .getOrNull()?.takeIf { it.year >= 1 }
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

/** Transliteration of Chavanni `nse_bhavcopy.py.HELD_PRICE_SERIES`
 * (line 58): series that price a held share/ETF, incl. government
 * securities GS/SG/TB. GB (Sovereign Gold Bonds) is Homefolio's SGB
 * series, added on top. Rows in any other series (BL, etc.) must be
 * filtered out before matching — never an any-series fallback. */
val HELD_PRICE_SERIES: Set<String> =
    setOf("EQ", "BE", "SM", "ST", "BZ", "GS", "SG", "TB", "GB")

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
 * NSE end-of-day bhavcopy CSV, transliterated from Chavanni
 * `core/feeds/nse_bhavcopy.py:parse_bhavcopy_csv` (+
 * `_extract_csv_from_zip`) @ 82c60bf:
 *  - UDiFF (current, since Jul 2024): TradDt,TckrSymb,SctySrs,ClsPric,
 *    PrvsClsgPric,ISIN,... (zip of one CSV), dates %Y-%m-%d
 *  - legacy cm bhav (pre-2024): SYMBOL/SERIES/CLOSE/PREVCLOSE/TIMESTAMP
 *    renamed to the UDiFF names when a TIMESTAMP column is present,
 *    dates %d-%b-%Y
 * Column names match exactly (the oracle's DictReader lookup is
 * case-sensitive); a missing column reads as empty for every row, so
 * an HTML soft-404 page or a layout without ISIN yields zero rows
 * rather than throwing. ISIN/symbol/series are stripped (Python
 * `strip()` set incl. U+0085/U+00A0, see [pyStrip]) and uppercased. A row is dropped when ISIN, symbol, date or close is
 * empty, when close or a non-empty prev_close is rejected by
 * `parse_event_decimal` (garbage, comma-grouped, exponent, >8dp,
 * negative — a garbage prev_close drops the whole row, it is not
 * nulled), when close is zero, when the date does not parse, or when
 * it is dated after today IST. A blank or zero prev_close is kept as
 * null. Trust the row's own date, never the file name: for a holiday
 * NSE's archive may re-serve the previous session's file.
 *
 * The full bhavdata layout (SYMBOL/SERIES/DATE1/CLOSE_PRICE, no ISIN
 * column) is not read: the oracle drops those rows for missing ISIN,
 * and no app caller fetches that file. The open/high/low/volume
 * fields are Homefolio representation the oracle does not read; they
 * never affect which rows are kept.
 */
object NseBhavcopyParser {
    // nse_bhavcopy.py `_OLD_COLUMNS`
    private val OLD_COLUMNS = mapOf(
        "SYMBOL" to "TckrSymb",
        "SERIES" to "SctySrs",
        "CLOSE" to "ClsPric",
        "PREVCLOSE" to "PrvsClsgPric",
        "TIMESTAMP" to "TradDt",
    )

    fun parseCsv(text: String, today: LocalDate = todayIst()): ParseResult<BhavcopyRow> {
        val records = csvRecords(text)
        if (records.isEmpty()) return ParseResult(emptyList(), 0)
        val header = records[0]
        val legacy = "TIMESTAMP" in header
        val names = if (legacy) header.map { OLD_COLUMNS[it] ?: it } else header
        // DictReader: a duplicated column name keeps its last value; a
        // missing column (or a short row) reads as empty.
        fun col(vararg candidates: String): Int =
            candidates.firstNotNullOfOrNull { name ->
                names.lastIndexOf(name).takeIf { it >= 0 }
            } ?: -1
        fun field(row: List<String>, index: Int): String =
            if (index >= 0) row.getOrNull(index).orEmpty() else ""

        val cIsin = col("ISIN")
        val cSymbol = col("TckrSymb")
        val cSeries = col("SctySrs")
        val cDate = col("TradDt")
        val cClose = col("ClsPric")
        val cPrev = col("PrvsClsgPric")
        // Homefolio-only fields; absent columns read as null.
        val cOpen = col("OpnPric", "OPEN_PRICE", "OPEN")
        val cHigh = col("HghPric", "HIGH_PRICE", "HIGH")
        val cLow = col("LwPric", "LOW_PRICE", "LOW")
        val cVol = col("TtlTradgVol", "TTL_TRD_QNTY", "TOTTRDQTY")

        val items = ArrayList<BhavcopyRow>()
        var skipped = 0
        for (row in records.drop(1)) {
            if (row.isEmpty()) continue // DictReader skips blank rows
            val isin = field(row, cIsin).pyStrip().uppercase(Locale.ROOT)
            val symbol = field(row, cSymbol).pyStrip().uppercase(Locale.ROOT)
            val series = field(row, cSeries).pyStrip().uppercase(Locale.ROOT)
            val dateText = field(row, cDate).pyStrip()
            val closeText = field(row, cClose).pyStrip()
            val prevText = field(row, cPrev).pyStrip()
            if (isin.isEmpty() || symbol.isEmpty() || dateText.isEmpty() || closeText.isEmpty()) {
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
            val dateText11 = dateText.take(11).pyStrip()
            val date = if (legacy) parseDayMonYear(dateText11) else parseIsoYmd(dateText11)
            if (date == null || date.isAfter(today)) {
                skipped++
                continue
            }
            items += BhavcopyRow(
                symbol = symbol,
                series = series,
                date = date,
                open = field(row, cOpen).pyStrip().toBigDecimalOrNull(),
                high = field(row, cHigh).pyStrip().toBigDecimalOrNull(),
                low = field(row, cLow).pyStrip().toBigDecimalOrNull(),
                close = close,
                prevClose = prevClose,
                // Live UDiFF volume is an integer; tolerate "12345.00" too.
                volume = field(row, cVol).pyStrip().let {
                    it.toLongOrNull() ?: it.toBigDecimalOrNull()?.toLong()
                },
                isin = isin,
            )
        }
        return ParseResult(items, skipped)
    }

    /**
     * UDiFF ships as a zip containing one CSV; unzip in-memory, no temp
     * files. Transliteration of Chavanni `_extract_csv_from_zip`
     * (nse_bhavcopy.py:133-152): the FIRST `.csv` entry in the archive
     * listing picks the name, and the body is then opened BY THAT NAME
     * (`zf.open(info.filename)`), so when the archive carries duplicate
     * entries with that exact name the LAST one is the content read —
     * a differently-named later `.csv` is never read. The body is
     * decoded utf-8-sig with replacement.
     *
     * KNOWN DIVERGENCE (deliberate, see core/feeds README): the
     * decompressed cap is [MAX_UNCOMPRESSED_BYTES] (32 MiB), not the
     * oracle's 150 MiB. On a phone the CSV is held several times over
     * (bytes + decoded String + csvRecords lists), so 150 MiB expanded
     * is an OOM/zip-bomb risk; the live CSV is well under 1 MB. The
     * cap applies to the entry actually opened (the last duplicate);
     * an oversized earlier duplicate is drained and discarded, not
     * retained. The oracle's extra pre-check of the FIRST entry's
     * declared `file_size` against 150 MiB is not replicated either,
     * so a crafted zip whose first duplicate exceeds 150 MiB while
     * its last duplicate is small parses here and raises there.
     */
    fun parseZip(
        bytes: ByteArray,
        maxUncompressedBytes: Long = MAX_UNCOMPRESSED_BYTES,
        today: LocalDate = todayIst(),
    ): ParseResult<BhavcopyRow> {
        var firstCsvName: String? = null
        var opened: ByteArray? = null
        var openedOversized = false
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.lowercase(Locale.ROOT).endsWith(".csv")) {
                    if (firstCsvName == null) firstCsvName = entry.name
                    if (entry.name == firstCsvName) {
                        var out: java.io.ByteArrayOutputStream? =
                            java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = zip.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > maxUncompressedBytes) {
                                // Drain without retaining: a later
                                // duplicate may still replace this one.
                                out = null
                            } else {
                                out?.write(buf, 0, read)
                            }
                        }
                        opened = out?.toByteArray()
                        openedOversized = out == null
                    }
                }
                entry = zip.nextEntry
            }
        }
        if (firstCsvName == null) {
            throw IllegalArgumentException("Bhavcopy zip contains no CSV file.")
        }
        require(!openedOversized) {
            "Bhavcopy CSV exceeds $maxUncompressedBytes uncompressed bytes"
        }
        val text = checkNotNull(opened).toString(Charsets.UTF_8)
            .removePrefix("\uFEFF")
        return parseCsv(text, today)
    }

    /**
     * 32 MiB decompressed cap — KNOWN DIVERGENCE from the oracle's
     * 150 MiB (`MAX_ZIP_UNCOMPRESSED`), kept for phone memory; see
     * [parseZip] and core/feeds README "Known divergences".
     */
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

/** One Yahoo close as traded (split-unadjusted), with its previous close. */
data class YahooClose(
    val date: LocalDate,
    val close: java.math.BigDecimal,
    /**
     * Previous settled close in the same series, or null for the first
     * bar and after a null/missing bar broke continuity (Chavanni
     * historical_equity.py:303-348: a null close breaks prev_close
     * pairing, it never pairs across the gap).
     */
    val prevClose: java.math.BigDecimal?,
)

data class YahooChart(
    val symbol: String,
    val currency: String?,
    val exchangeTimezone: String?,
    /**
     * (date in exchange timezone, close as traded). Yahoo serves
     * closes backward-adjusted for splits/bonuses; pre-ex-date closes
     * are un-adjusted by the split factor so they match the units
     * held then (Chavanni historical_equity.py:366-376). Null closes
     * (holidays) dropped.
     */
    val closes: List<NavOnDate>,
    val adjustedCloses: List<NavOnDate>,
    /** Split/bonus ex-date -> units after for one unit before. */
    val splits: Map<LocalDate, java.math.BigDecimal> = emptyMap(),
    /** Closes with prev_close pairing, chronological. */
    val closesWithPrev: List<YahooClose> = emptyList(),
) {
    fun toPricePoints(fetchedAt: Instant): List<PricePoint> =
        closes.map { PricePoint(symbol, it.nav, it.date, fetchedAt, FeedSource.YAHOO_CHART) }
}

/**
 * Yahoo chart API (undocumented fallback): chart.result[0] with parallel
 * timestamp[] and indicators.quote[0].close[] arrays; meta carries symbol,
 * currency, exchangeTimezoneName. chart.error is non-null on bad symbols.
 * events.splits carries split/bonus ex-dates (requested via
 * events=split): one event may cover a split and a bonus on the same
 * day, so factors for one ex-date multiply (Chavanni _yahoo_splits).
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

        val splits = parseSplits(result, tz)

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

        val closesWithPrev = unadjustedCloses(
            timestamps,
            quote["close"]?.asJsonArray("quote.close"),
            tz,
            splits,
        )
        return YahooChart(
            symbol = meta.optString("symbol") ?: "",
            currency = meta.optString("currency"),
            exchangeTimezone = meta.optString("exchangeTimezoneName"),
            closes = closesWithPrev.map { NavOnDate(it.date, it.close) },
            adjustedCloses = series(adj["adjclose"]?.asJsonArray("adjclose.adjclose")),
            splits = splits,
            closesWithPrev = closesWithPrev,
        )
    }

    /** events.splits: ex-date (exchange tz) -> units after / before. */
    private fun parseSplits(
        result: Map<String, Any?>,
        tz: ZoneId,
    ): Map<LocalDate, BigDecimal> {
        val events = result["events"]?.asJsonObject("events") ?: return emptyMap()
        val raw = events["splits"]?.asJsonObject("events.splits")
            ?: return emptyMap()
        val out = mutableMapOf<LocalDate, BigDecimal>()
        for (value in raw.values) {
            val split = value as? Map<*, *> ?: continue
            val epoch = (split["date"] as? BigDecimal)?.toLong() ?: continue
            val numerator = split["numerator"] as? BigDecimal ?: continue
            val denominator = split["denominator"] as? BigDecimal ?: continue
            if (numerator.signum() <= 0 || denominator.signum() <= 0) continue
            val exDate = Instant.ofEpochSecond(epoch).atZone(tz).toLocalDate()
            val factor = numerator.divide(
                denominator, 12, java.math.RoundingMode.HALF_UP,
            )
            out[exDate] = (out[exDate] ?: BigDecimal.ONE).multiply(factor)
        }
        return out
    }

    /**
     * Closes as traded, chronological, with prev_close pairing.
     * Transliteration of Chavanni historical_equity.py:303-348 +
     * 366-376: a null/invalid bar breaks prev_close continuity,
     * duplicate dates keep the last bar (first null-gap flag), and
     * every close before an ex-date is multiplied back by that
     * split's factor (rounded to 2dp, as Chavanni stores them).
     */
    private fun unadjustedCloses(
        timestamps: List<Any?>,
        values: List<Any?>?,
        tz: ZoneId,
        splits: Map<LocalDate, BigDecimal>,
    ): List<YahooClose> {
        if (values == null) return emptyList()
        require(values.size == timestamps.size) {
            "Yahoo series length ${values.size} != timestamp length ${timestamps.size}"
        }
        val byDate = mutableMapOf<LocalDate, BigDecimal>()
        val nullGapBefore = mutableMapOf<LocalDate, Boolean>()
        var sawNullSinceLast = false
        for ((ts, value) in timestamps.zip(values)) {
            val epoch = (ts as? BigDecimal)?.toLong()
            if (epoch == null) {
                sawNullSinceLast = true
                continue
            }
            val date = Instant.ofEpochSecond(epoch).atZone(tz).toLocalDate()
            val close = value as? BigDecimal
            if (close == null || close.signum() <= 0) {
                sawNullSinceLast = true
                continue
            }
            var unadjusted = close
            var factor = BigDecimal.ONE
            for ((exDate, splitFactor) in splits) {
                if (date.isBefore(exDate)) factor = factor.multiply(splitFactor)
            }
            if (factor.compareTo(BigDecimal.ONE) != 0) {
                unadjusted = close.multiply(factor)
                    .setScale(2, java.math.RoundingMode.HALF_UP)
            }
            if (unadjusted.signum() <= 0) {
                sawNullSinceLast = true
                continue
            }
            if (date !in byDate) nullGapBefore[date] = sawNullSinceLast
            byDate[date] = unadjusted
            sawNullSinceLast = false
        }
        val out = mutableListOf<YahooClose>()
        var prev: BigDecimal? = null
        for (date in byDate.keys.sorted()) {
            val price = byDate.getValue(date)
            val prevClose = if (nullGapBefore[date] == true) null else prev
            out += YahooClose(date, price, prevClose)
            prev = price
        }
        return out
    }
}
