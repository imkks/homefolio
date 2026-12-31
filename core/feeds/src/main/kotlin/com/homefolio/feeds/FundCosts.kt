package com.homefolio.feeds

import java.util.Locale

import java.io.InputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * Published MF expense ratios + exit-load terms (TigZig's copy of the
 * filings). Transliteration of Chavanni `core/feeds/fund_costs.py`
 * pure parts: gzip unpack with caps, CSV parse, terms reading, and
 * the replace-only-if-not-much-shorter guards.
 *
 * One public file covers every scheme; the request says nothing
 * about holdings. A damaged/incomplete/much-shorter file is refused
 * as a whole and saved ratios are kept (caller enforces by only
 * replacing after [validateReplacement] passes). A single unreadable
 * value is stored as missing, never guessed. Exit-load terms are
 * kept word for word; a file without their columns still saves ratios.
 *
 * HESITATION (flagged, not silently resolved): TigZig licence/terms
 * for redistribution in an Android app are unknown (parity report).
 * The source is therefore OFF by default after consent
 * ([FeedSource.FUND_COSTS]) and nothing in the app fetches it yet;
 * persistence (fund_expense_ratios table) does not exist in
 * Homefolio. Do not enable by default without Keshav's call.
 */
data class FundCostRow(
    val schemeCode: String,
    val isin: String?,
    val isin2: String?,
    /** Plain decimal strings as the oracle stores them, or null. */
    val terRegular: String?,
    val terDirect: String?,
    val terDate: String?,
    val isActive: Boolean?,
    val exitLoad: String?,
    val exitLoadWithheld: Boolean,
    val documentDate: String?,
)

object FundCosts {
    const val MAX_DOWNLOAD_BYTES: Int = 20 * 1024 * 1024
    const val MAX_UNPACKED_BYTES: Long = 200L * 1024 * 1024
    const val MIN_SCHEMES: Int = 5000
    private val MAX_TER = BigDecimal("10")
    private val COLUMNS = listOf(
        "scheme_code", "isin", "isin2", "ter_date", "ter_regular", "ter_direct", "source",
    )
    private val TERMS_COLUMNS = listOf(
        "is_active", "ssd_exit_load", "ssd_doc_date", "ssd_withheld_fields",
    )
    private const val KEPT = "kept saved expense ratios."

    private fun damaged(why: String) =
        IllegalArgumentException("Expense ratio file $why; $KEPT")

    /**
     * Gunzip with the oracle caps; damaged input throws [damaged].
     * Python `gzip.decompress` reads EVERY concatenated member and
     * refuses trailing bytes that are not another member;
     * `GZIPInputStream` silently stops after the first member and
     * ignores the rest, so members are walked explicitly by
     * [GzipMemberInputStream] (CRC + ISIZE verified per member).
     */
    fun unpack(raw: ByteArray): ByteArray {
        require(raw.size <= MAX_DOWNLOAD_BYTES) {
            throw damaged("is over ${MAX_DOWNLOAD_BYTES / (1024 * 1024)} MB")
        }
        val out = java.io.ByteArrayOutputStream()
        try {
            GzipMemberInputStream(raw).use { packed ->
                val buf = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    val read = packed.read(buf)
                    if (read < 0) break
                    size += read
                    if (size > MAX_UNPACKED_BYTES) {
                        throw damaged(
                            "unpacks to over ${MAX_UNPACKED_BYTES / (1024 * 1024)} MB",
                        )
                    }
                    out.write(buf, 0, read)
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw damaged("can't be unpacked (${e.message})")
        }
        return out.toByteArray()
    }

    /** Python Decimal(raw) acceptance, then 0 < value <= 10, plain format. */
    internal fun ratio(raw: String): String? {
        val value = pythonDecimalOrNull(raw) ?: return null
        if (value.signum() <= 0 || value > MAX_TER) return null
        return value.toPlainString()
    }

    internal fun pastDate(raw: String, today: LocalDate): String? {
        val value = pythonIsoDateOrNull(raw) ?: return null
        return if (!value.isAfter(today)) value.toString() else null
    }

    /** Day of a scheme document timestamp, e.g. `2026-09-01 13:54:38`. */
    internal fun documentDate(raw: String, today: LocalDate): String? {
        val value = pythonDateTimeDateOrNull(raw) ?: return null
        return if (!value.isAfter(today)) value.toString() else null
    }

    private data class Terms(
        val isActive: Boolean?,
        val exitLoad: String?,
        val withheld: Boolean,
        val documentDate: String?,
    )

    private fun terms(record: Map<String, String?>, today: LocalDate): Terms {
        val cell = TERMS_COLUMNS.associateWith { (record[it] ?: "").pyStrip() }
        // Written as `reason:field,field`.
        // Oracle re.split(r"[:,\s]+", ...): \s is Unicode whitespace.
        val withheld = "exit_load" in pyReSplitColonCommaWhitespace(
            cell.getValue("ssd_withheld_fields"),
        )
        val text = cell.getValue("ssd_exit_load").replace("\r\n", "\n")
        return Terms(
            isActive = cell.getValue("is_active").lowercase(Locale.ROOT) == "true",
            exitLoad = if (withheld) null else text.ifEmpty { null },
            withheld = withheld,
            documentDate = documentDate(cell.getValue("ssd_doc_date"), today),
        )
    }

    private val NO_TERMS = Terms(null, null, false, null)

    /**
     * Parse the unpacked CSV text (utf-8-sig already stripped by
     * caller or here). Throws [damaged] on missing columns, missing/
     * repeated scheme code, or unreadable CSV.
     */
    fun parse(text: String, today: LocalDate): List<FundCostRow> {
        val reader = CsvRecordReader(
            java.io.StringReader(text.removePrefix("\uFEFF")),
        )
        return parseRecords(today) { reader.next() }
    }

    private fun parseRecords(
        today: LocalDate,
        nextRecord: () -> List<String>?,
    ): List<FundCostRow> {
        val header = try {
            nextRecord()
        } catch (e: IllegalArgumentException) {
            throw damaged("can't be read (${e.message})")
        } ?: emptyList()
        val missing = COLUMNS.filter { it !in header }
        if (missing.isNotEmpty()) {
            throw damaged("has no ${missing.joinToString(", ")} column")
        }
        val hasTerms = TERMS_COLUMNS.all { it in header }
        // DictReader: duplicate header name, last column wins; a short
        // row reads missing cells as None -> "".
        fun recordOf(row: List<String>): Map<String, String?> =
            header.withIndex().associate { (i, name) -> name to row.getOrNull(i) }
        val rows = LinkedHashMap<String, FundCostRow>()
        while (true) {
            val raw = try {
                nextRecord()
            } catch (e: IllegalArgumentException) {
                throw damaged("can't be read (${e.message})")
            } ?: break
            if (raw.isEmpty()) continue // DictReader skips blank lines
            val record = recordOf(raw)
            val cell = COLUMNS.associateWith { (record[it] ?: "").pyStrip() }
            // The file also lists SEBI's Specialised Investment Funds.
            if (cell.getValue("source") != "MF") continue
            val code = cell.getValue("scheme_code")
            if (code.isEmpty() || code in rows) {
                throw damaged("has a missing or repeated scheme code")
            }
            val t = if (hasTerms) terms(record, today) else NO_TERMS
            rows[code] = FundCostRow(
                schemeCode = code,
                isin = cell.getValue("isin").uppercase(Locale.ROOT).ifEmpty { null },
                isin2 = cell.getValue("isin2").uppercase(Locale.ROOT).ifEmpty { null },
                terRegular = ratio(cell.getValue("ter_regular")),
                terDirect = ratio(cell.getValue("ter_direct")),
                terDate = pastDate(cell.getValue("ter_date"), today),
                isActive = t.isActive,
                exitLoad = t.exitLoad,
                exitLoadWithheld = t.withheld,
                documentDate = t.documentDate,
            )
        }
        return rows.values.toList()
    }

    /**
     * Parse a downloaded .csv.gz payload end to end, streaming:
     * gzip members inflate into a strict UTF-8 reader feeding the
     * CSV record reader, so the unpacked bytes (up to the 200 MB
     * cap), the full text and every record are never all retained;
     * only the resulting rows are. The unpacked-size cap is counted
     * as bytes flow through.
     */
    fun parseGzip(raw: ByteArray, today: LocalDate): List<FundCostRow> {
        require(raw.size <= MAX_DOWNLOAD_BYTES) {
            throw damaged("is over ${MAX_DOWNLOAD_BYTES / (1024 * 1024)} MB")
        }
        var unpacked = 0L
        val counting = object : InputStream() {
            private val inner = GzipMemberInputStream(raw)
            override fun read(): Int {
                val b = inner.read()
                if (b >= 0) count(1)
                return b
            }
            override fun read(buf: ByteArray, off: Int, len: Int): Int {
                val n = inner.read(buf, off, len)
                if (n > 0) count(n)
                return n
            }
            private fun count(n: Int) {
                unpacked += n
                if (unpacked > MAX_UNPACKED_BYTES) {
                    throw damaged(
                        "unpacks to over ${MAX_UNPACKED_BYTES / (1024 * 1024)} MB",
                    )
                }
            }
            override fun close() = inner.close()
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        val textReader = java.io.BufferedReader(
            java.io.InputStreamReader(counting, decoder), 64 * 1024,
        )
        val csv = CsvRecordReader(textReader)
        return try {
            // utf-8-sig: drop one leading BOM if present. Inside the
            // try: a corrupt/empty gzip surfaces on this first read.
            textReader.mark(1)
            if (textReader.read() != '\uFEFF'.code) textReader.reset()
            parseRecords(today) { csv.next() }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw damaged("is not valid UTF-8")
        } catch (e: Exception) {
            // Gzip stream damage surfaces mid-read as IOException.
            throw damaged("can't be unpacked (${e.message})")
        } finally {
            runCatching { textReader.close() }
        }
    }

    /**
     * Oracle sync guards: refuse a file listing far fewer schemes, or
     * far fewer dated ratios, than what is saved. [saved] and
     * [savedWithRatios] are the saved counts (0 when nothing saved).
     * Returns schemes with a dated ratio (date + any ratio) on success.
     */
    fun validateReplacement(
        rows: List<FundCostRow>,
        saved: Int,
        savedWithRatios: Int,
    ): Int {
        // Any-non-null contract: a scheme counts as having a dated
        // ratio when its TER date is known and at least one of the
        // Regular/Direct ratios is known — requiring both ratios
        // refused files where one plan's ratio is legitimately
        // unpublished. [savedWithRatios] must be counted the same way.
        val withRatios = rows.count {
            it.terDate != null && (it.terRegular != null || it.terDirect != null)
        }
        if (rows.size < MIN_SCHEMES || rows.size * 2 < saved) {
            throw damaged("lists only ${rows.size} mutual fund schemes")
        }
        if (withRatios * 2 < maxOf(MIN_SCHEMES, savedWithRatios)) {
            throw damaged("has dated ratios for only $withRatios schemes")
        }
        return withRatios
    }
}

/** Strict UTF-8 decode (Python errors="strict"); throws on malformed. */
internal fun decodeUtf8Strict(bytes: ByteArray): String {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
    return try {
        decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) {
        throw IllegalArgumentException("not valid UTF-8", e)
    }
}

/**
 * Python `Decimal(text)` acceptance: optional sign, digits with
 * single underscores between digits, optional fraction/exponent,
 * also Infinity/NaN words (returned null here via finite check by
 * callers that need it — this helper returns null for non-finite).
 * Surrounding whitespace is stripped by Decimal itself.
 */
internal fun pythonDecimalOrNull(raw: String): BigDecimal? {
    val text = raw.pyStrip()
    if (text.isEmpty()) return null
    if (Regex("""^[+-]?(inf(inity)?|nan\d*)$""", RegexOption.IGNORE_CASE).matches(text)) {
        return null
    }
    // Underscores only between digits (Python numeric literal rule
    // Decimal follows): reject leading/trailing/doubled/adjacent-to-dot.
    if (text.contains('_')) {
        if (!Regex("""^[+-]?\d(_?\d)*(\.\d(_?\d)*)?([eE][+-]?\d(_?\d)*)?$""").matches(text) &&
            !Regex("""^[+-]?\.\d(_?\d)*([eE][+-]?\d(_?\d)*)?$""").matches(text)
        ) {
            return null
        }
    }
    val cleaned = text.replace("_", "")
    if (!Regex("""^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$""").matches(cleaned)) {
        return null
    }
    return runCatching { BigDecimal(cleaned) }.getOrNull()
}

/**
 * Python `date.fromisoformat` (3.11+): YYYY-MM-DD, YYYYMMDD, and ISO
 * week dates YYYY-Www-D / YYYYWwwD. Year must be >= 1 (Python dates
 * start at year 1; LocalDate happily accepts year 0). Returns null
 * where Python raises.
 */
internal fun pythonIsoDateOrNull(raw: String): LocalDate? {
    Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(raw)?.let { m ->
        return runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }.getOrNull()?.takeIf { it.year >= 1 }
    }
    Regex("""^(\d{4})(\d{2})(\d{2})$""").matchEntire(raw)?.let { m ->
        return runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }.getOrNull()?.takeIf { it.year >= 1 }
    }
    val week = Regex("""^(\d{4})-W(\d{2})-(\d)$""").matchEntire(raw)
        ?: Regex("""^(\d{4})W(\d{2})(\d)$""").matchEntire(raw)
    week?.let { m ->
        val year = m.groupValues[1].toInt()
        val weekNo = m.groupValues[2].toInt()
        val dow = m.groupValues[3].toInt()
        if (year < 1 || weekNo !in 1..53 || dow !in 1..7) return null
        val jan4 = LocalDate.of(year, 1, 4)
        val monday = jan4.minusDays((jan4.dayOfWeek.value - 1).toLong())
        val date = monday.plusWeeks((weekNo - 1).toLong()).plusDays((dow - 1).toLong())
        // Week 53 exists only in some years; the round-trip check
        // refuses it where Python does.
        val iso = java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR
        val isoYear = java.time.temporal.IsoFields.WEEK_BASED_YEAR
        return date.takeIf {
            it.get(isoYear) == year && it.get(iso) == weekNo
        }
    }
    return null
}

/**
 * Date part of Python `datetime.fromisoformat` (3.11+): an ISO date
 * ([pythonIsoDateOrNull] grammar), optionally followed by ONE
 * separator character and a time: HH:MM[:SS[.fraction]] or basic
 * HHMM[SS[.fraction]], with optional offset Z/z or
 * ±HH:MM[:SS[.fraction]] / ±HHMM[SS[.fraction]] (offset < 24h).
 * Every field is range-checked (seconds 60+, offset 99:99, hour 24
 * all refuse, as Python does). Returns null where Python raises.
 */
internal fun pythonDateTimeDateOrNull(raw: String): LocalDate? {
    pythonIsoDateOrNull(raw)?.let { return it }
    // Date is 8 (basic/week-basic) or 10 (extended) chars, then one
    // separator char, then the time.
    for (dateLen in intArrayOf(10, 8)) {
        if (raw.length <= dateLen + 1) continue
        val date = pythonIsoDateOrNull(raw.substring(0, dateLen)) ?: continue
        if (isIsoTime(raw.substring(dateLen + 1))) return date
    }
    return null
}

private fun isIsoTime(raw: String): Boolean {
    var rest = raw
    // Offset suffix.
    when {
        rest.endsWith("Z") || rest.endsWith("z") -> rest = rest.dropLast(1)
        else -> {
            val signAt = rest.indexOfFirst { it == '+' || it == '-' }
            if (signAt >= 0) {
                if (!isIsoOffset(rest.substring(signAt + 1))) return false
                rest = rest.substring(0, signAt)
            }
        }
    }
    // Fractional seconds ride on the seconds field.
    val dotAt = rest.indexOf('.')
    if (dotAt >= 0) {
        val frac = rest.substring(dotAt + 1)
        if (frac.isEmpty() || !frac.all { it in '0'..'9' }) return false
        rest = rest.substring(0, dotAt)
    }
    val hh: Int
    val mm: Int
    var ss = 0
    if (':' in rest) {
        val bits = rest.split(':')
        if (bits.size !in 2..3) return false
        if (bits.any { it.length != 2 || !it.all { c -> c in '0'..'9' } }) return false
        hh = bits[0].toInt(); mm = bits[1].toInt()
        if (bits.size == 3) ss = bits[2].toInt()
    } else {
        if (rest.length !in intArrayOf(4, 6) ||
            !rest.all { it in '0'..'9' }
        ) {
            return false
        }
        hh = rest.substring(0, 2).toInt()
        mm = rest.substring(2, 4).toInt()
        if (rest.length == 6) ss = rest.substring(4, 6).toInt()
    }
    return hh in 0..23 && mm in 0..59 && ss in 0..59
}

private fun isIsoOffset(raw: String): Boolean {
    var rest = raw
    val dotAt = rest.indexOf('.')
    if (dotAt >= 0) {
        val frac = rest.substring(dotAt + 1)
        if (frac.isEmpty() || !frac.all { it in '0'..'9' }) return false
        rest = rest.substring(0, dotAt)
    }
    val hh: Int
    val mm: Int
    var ss = 0
    if (':' in rest) {
        val bits = rest.split(':')
        if (bits.size !in 2..3) return false
        if (bits.any { it.length != 2 || !it.all { c -> c in '0'..'9' } }) return false
        hh = bits[0].toInt(); mm = bits[1].toInt()
        if (bits.size == 3) ss = bits[2].toInt()
    } else {
        if (rest.length !in intArrayOf(4, 6) ||
            !rest.all { it in '0'..'9' }
        ) {
            return false
        }
        hh = rest.substring(0, 2).toInt()
        mm = rest.substring(2, 4).toInt()
        if (rest.length == 6) ss = rest.substring(4, 6).toInt()
    }
    if (mm !in 0..59 || ss !in 0..59) return false
    // Python timezone offsets must be strictly inside +/-24h.
    return hh < 24
}

/**
 * Gzip reader with Python `gzip.decompress` member semantics:
 * concatenated members are all read, each member's CRC32 and ISIZE
 * trailer is verified, and any trailing byte that does not start a
 * valid member is an error (never silently ignored). Streams: only
 * the caller's output buffer is held.
 */
internal class GzipMemberInputStream(
    private val raw: ByteArray,
) : InputStream() {
    private var pos = 0
    private var inflater: Inflater? = null
    private var crc = CRC32()
    private var memberOut = 0L
    private var memberDataStart = 0
    private var done = false
    private val single = ByteArray(1)

    override fun read(): Int {
        val n = read(single, 0, 1)
        return if (n < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            if (done) return -1
            val inf = inflater ?: startMember() ?: run {
                done = true
                return -1
            }
            val n = try {
                inf.inflate(buf, off, len)
            } catch (e: java.util.zip.DataFormatException) {
                throw java.io.IOException("corrupt gzip data: ${e.message}", e)
            }
            if (n > 0) {
                crc.update(buf, off, n)
                memberOut += n
                return n
            }
            if (inf.finished()) {
                finishMember(inf)
                inflater = null
                // Loop: next member, trailing-garbage refusal, or EOF.
                continue
            }
            if (inf.needsInput() || inf.needsDictionary()) {
                throw java.io.IOException("truncated gzip member")
            }
            // n == 0 without progress flags should not spin.
            throw java.io.IOException("corrupt gzip data")
        }
    }

    /** Parse one member header at [pos]; null only at clean EOF. */
    private fun startMember(): Inflater? {
        if (pos == raw.size) {
            if (memberDataStart == 0 && pos == 0) {
                throw java.io.IOException("empty gzip payload")
            }
            return null
        }
        fun byteAt(i: Int): Int =
            if (i < raw.size) raw[i].toInt() and 0xFF
            else throw java.io.IOException("truncated gzip header")
        if (byteAt(pos) != 0x1F || byteAt(pos + 1) != 0x8B) {
            throw java.io.IOException(
                if (pos == 0) "not a gzipped file"
                else "trailing bytes after gzip member",
            )
        }
        if (byteAt(pos + 2) != 8) {
            throw java.io.IOException("unknown gzip compression method")
        }
        val flags = byteAt(pos + 3)
        if (flags and 0xE0 != 0) {
            throw java.io.IOException("unknown gzip header flags")
        }
        var p = pos + 10
        // MTIME(4) XFL(1) OS(1) already stepped over.
        if (flags and 0x04 != 0) { // FEXTRA
            val xlen = byteAt(p) or (byteAt(p + 1) shl 8)
            p += 2 + xlen
            if (p > raw.size) throw java.io.IOException("truncated gzip header")
        }
        if (flags and 0x08 != 0) { // FNAME, zero-terminated
            while (byteAt(p) != 0) p++
            p++
        }
        if (flags and 0x10 != 0) { // FCOMMENT, zero-terminated
            while (byteAt(p) != 0) p++
            p++
        }
        if (flags and 0x02 != 0) p += 2 // FHCRC (not verified, as before)
        if (p > raw.size) throw java.io.IOException("truncated gzip header")
        memberDataStart = p
        crc = CRC32()
        memberOut = 0
        val inf = Inflater(true)
        inf.setInput(raw, p, raw.size - p)
        inflater = inf
        return inf
    }

    private fun finishMember(inf: Inflater) {
        val trailerAt = memberDataStart + inf.totalIn.toInt()
        if (trailerAt + 8 > raw.size) {
            throw java.io.IOException("truncated gzip trailer")
        }
        fun le32(at: Int): Long =
            (raw[at].toLong() and 0xFF) or
                ((raw[at + 1].toLong() and 0xFF) shl 8) or
                ((raw[at + 2].toLong() and 0xFF) shl 16) or
                ((raw[at + 3].toLong() and 0xFF) shl 24)
        if (le32(trailerAt) != crc.value) {
            throw java.io.IOException("gzip CRC check failed")
        }
        if (le32(trailerAt + 4) != (memberOut and 0xFFFF_FFFFL)) {
            throw java.io.IOException("gzip size check failed")
        }
        pos = trailerAt + 8
        inf.end()
    }

    override fun close() {
        inflater?.end()
        inflater = null
        done = true
    }
}

/** Python `re.split(r"[:,\s]+", text)`: runs of :, comma or Python whitespace. */
private fun pyReSplitColonCommaWhitespace(text: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var inDelim = false
    for (c in text) {
        if (c == ':' || c == ',' || c in PY_WHITESPACE) {
            if (!inDelim) { out += cur.toString(); cur.clear(); inDelim = true }
        } else { cur.append(c); inDelim = false }
    }
    out += cur.toString()
    return out
}
