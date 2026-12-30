package com.homefolio.feeds

import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * NSE PR-zip (`bc*.csv`) corporate-action facts + dividend announcements.
 *
 * Line-by-line transliteration of Chavanni
 * `core/feeds/corporate_actions_nse.py` (pure parts: purpose
 * classification, routine-purpose filter, bc CSV reading, PR-zip
 * extraction, day-share ISIN matching) and
 * `core/feeds/dividend_announcements.py` (amount reading), plus the
 * strict purpose-ratio parser from `core/feeds/ca_ratios.py`
 * (`parse_nse_purpose`, in [CaRatios.parseNsePurpose]).
 *
 * NOT here, deliberately: storing rows, resolving ISINs against the
 * ledger, the proposer, missed-ISIN search and coverage persistence.
 * Those need Room tables (`corporate_action_feed`,
 * `dividend_announcements`, review queue) that do not exist in
 * Homefolio yet — see docs/parity-loop-2026-12-30.md. This file only
 * turns a downloaded bulk file (same for every user, nothing about
 * holdings in the request) into facts; it makes no proposal decision
 * and records no corporate action.
 */
data class NseBcRow(
    val tradeDate: LocalDate,
    val symbol: String,
    val series: String,
    val exDate: LocalDate,
    val recordDate: LocalDate?,
    val rawPurpose: String,
    val eventCategory: String,
    /** NSE gave no ex-date, so [exDate] holds the record date. */
    val exDateFromRecordDate: Boolean = false,
)

data class DividendRow(
    val symbol: String,
    val exDate: LocalDate?,
    val recordDate: LocalDate?,
    val rawPurpose: String,
)

object CorporateActionsFeed {
    const val MAX_PR_ZIP_COMPRESSED: Int = 25 * 1024 * 1024
    const val DEFAULT_CA_GAP_FILL_DAYS: Int = 14
    const val MAX_BACKFILL_SPAN_DAYS: Int = 366

    /** Equity / ETF / SME series to keep; debt/bond/block ignored. */
    val ALLOWED_EQUITY_SERIES: Set<String> = setOf("EQ", "BE", "BZ", "SM", "ST")

    private val BC_FILENAME_EXACT_RE = Regex("""^bc\d{6}\.csv$""", RegexOption.IGNORE_CASE)
    private val BC_FILENAME_FALLBACK_RE = Regex("""^bc.*\.csv$""", RegexOption.IGNORE_CASE)

    // Structural action detectors (case-insensitive). NSE shortens
    // words and can leave out the space after them.
    private val SPLIT_RE = Regex(
        """\b(?:FV\s*SPLT|CNSLDATN|(?:FACE\s+VALUE\s+SPLIT|SUB[-\s]?DIVISION|SPLIT|CONSOLIDATION)\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val BONUS_RE = Regex("""\bBONUS(?![A-Z])""", RegexOption.IGNORE_CASE)
    private val DEMERGER_RE = Regex(
        """\b(?:DEMERGER|DE-MERGER|SPIN[-\s]?OFF|SPINOFF)\b""", RegexOption.IGNORE_CASE,
    )
    private val MERGER_RE = Regex("""\b(?:MERGER|AMALGAMATION)\b""", RegexOption.IGNORE_CASE)
    private val RIGHTS_RE = Regex(
        """\b(?:RIGHTS?\s+ISSUE|(?:RIGHTS|RGHTS|RGTS)(?![A-Z]))""", RegexOption.IGNORE_CASE,
    )
    private val CAP_RED_RE = Regex(
        """\b(?:CAPITAL\s+REDUCTION|REDUCTION\s+OF\s+CAPITAL|FACE\s+VALUE\s+REDUCTION)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val ROUTINE_CLAUSE_RE = Regex(
        """^(?:""" +
            """(?:INT|NT|INTERIM|FIN|FINAL|SPL|SPECIAL|ANN|ANNUAL)?[\s.-]*DIV(?:IDEND)?\b\D*(?:\d+(?:\.\d+)?)?\D*""" +
            """|AGM\b.*|EGM\b.*|ANNUAL\s+GENERAL\s+MEETING\b.*""" +
            """|EXTRA[-\s]?ORDINARY\s+GENERAL\s+MEETING\b.*|BOOK\s+CLOSURE\b.*""" +
            """|INTEREST\s+PAYMENT\b.*|INTEREST\b.*|E[-\s]?VOTING\b.*""" +
            """|REDEMPTION\b.*|BUY\s*BACK\b.*|BUYBACK\b.*""" +
            """|RECORD\s+DATE\s+FOR\s+(?:DIVIDEND|INTEREST)\b.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val TWO_DIVIDENDS_RE = Regex(
        """(?:INT|FIN)?\s*DI?V\s*/?\s*SPL?\s*DI?V[\s-]*(?:R[SE]\.?)?\s*\d+(?:\.\d+)?""" +
            """\s*[&/]\s*(?:R[SE]\.?)?\s*\d+(?:\.\d+)?(?:\s*PER\s+SH(?:ARE)?)?""",
        RegexOption.IGNORE_CASE,
    )
    private val CLAUSE_SPLIT_RE = Regex("""\s*(?:/|;|,|&|\band\b|\+)\s*""", RegexOption.IGNORE_CASE)

    /**
     * Parse NSE `bc` CSV date: DD/MM/YYYY, YYYY-MM-DD, DD-MMM-YYYY,
     * DD-MM-YYYY, DD MMM YYYY. Blank/dash/NIL/N/A/NA/NULL is null;
     * anything else unrecognised throws (oracle raises ValueError).
     * Python strptime accepts 1-2 digit day/month and any-case month.
     */
    fun parseNseCaDate(raw: String?): LocalDate? {
        val text = (raw ?: "").pyStrip()
        if (text.isEmpty() || text.uppercase(Locale.ROOT) in
            setOf("-", "--", "NIL", "N/A", "NA", "NULL")
        ) {
            return null
        }
        // %d/%m/%Y
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""").matchEntire(text)?.let { m ->
            return dateOrNull(m.groupValues[3], m.groupValues[2], m.groupValues[1])
                ?: throw unrecognized(raw)
        }
        // %Y-%m-%d (strptime also accepts 1-2 digit month/day)
        Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").matchEntire(text)?.let { m ->
            return dateOrNull(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                ?: throw unrecognized(raw)
        }
        // %d-%b-%Y
        parseDayMonYear(text)?.let { return it }
        // %d-%m-%Y
        Regex("""^(\d{1,2})-(\d{1,2})-(\d{4})$""").matchEntire(text)?.let { m ->
            return dateOrNull(m.groupValues[3], m.groupValues[2], m.groupValues[1])
                ?: throw unrecognized(raw)
        }
        // %d %b %Y
        Regex("""^(\d{1,2}) ([A-Za-z]{3}) (\d{4})$""").matchEntire(text)?.let { m ->
            return parseDayMonYear(
                "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}",
            ) ?: throw unrecognized(raw)
        }
        throw unrecognized(raw)
    }

    private fun unrecognized(raw: String?) = IllegalArgumentException(
        "Unrecognized NSE corporate-action date format: '$raw'",
    )

    private fun dateOrNull(y: String, m: String, d: String): LocalDate? =
        runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }
            .getOrNull()?.takeIf { it.year >= 1 }

    /** True only when every clause is a routine dividend/AGM/etc notice. */
    fun isPurelyRoutinePurpose(purpose: String): Boolean {
        val text = purpose.pyStrip()
        if (text.isEmpty()) return true
        if (SPLIT_RE.containsMatchIn(text) || BONUS_RE.containsMatchIn(text) ||
            DEMERGER_RE.containsMatchIn(text) || MERGER_RE.containsMatchIn(text) ||
            RIGHTS_RE.containsMatchIn(text) || CAP_RED_RE.containsMatchIn(text)
        ) {
            return false
        }
        if (TWO_DIVIDENDS_RE.matchEntire(text) != null) return true
        // "RS 5/-" is an amount, not the end of a clause.
        val clauses = CLAUSE_SPLIT_RE.split(text.replace("/-", " "))
            .map { it.pyStrip() }.filter { it.isNotEmpty() }
        if (clauses.isEmpty()) return true
        return clauses.all { ROUTINE_CLAUSE_RE.matchEntire(it) != null }
    }

    /** Tag a structural purpose without making proposal decisions. */
    fun classifyNsePurpose(purpose: String): String {
        val hasSplit = SPLIT_RE.containsMatchIn(purpose)
        val hasBonus = BONUS_RE.containsMatchIn(purpose)
        return when {
            hasSplit && hasBonus -> "split_and_bonus"
            hasSplit -> "split"
            hasBonus -> "bonus"
            DEMERGER_RE.containsMatchIn(purpose) -> "demerger"
            MERGER_RE.containsMatchIn(purpose) -> "merger"
            RIGHTS_RE.containsMatchIn(purpose) -> "rights"
            CAP_RED_RE.containsMatchIn(purpose) -> "capital_reduction"
            else -> "other_unparsed"
        }
    }

    /**
     * Extract `(csvFilename, csvText)` for `bc*.csv` from a PR zip.
     * Throws if oversized, corrupt, encrypted, or missing `bc*.csv`.
     * Uncompressed cap is Homefolio's 32 MiB phone cap, a KNOWN
     * DIVERGENCE from Chavanni's 150 MiB MAX_ZIP_UNCOMPRESSED (same
     * divergence as the bhavcopy zip cap).
     */
    fun extractBcCsvFromPrZip(zipBytes: ByteArray): Pair<String, String> {
        require(zipBytes.size <= MAX_PR_ZIP_COMPRESSED) {
            "NSE PR zip exceeds ${MAX_PR_ZIP_COMPRESSED / (1024 * 1024)} MB safety limit."
        }
        // Stream the archive retaining ONLY bc candidates: the first
        // exact bcNNNNNN.csv wins, else the first bc*.csv fallback.
        // Every other entry is skipped unread (ZipInputStream discards
        // it on nextEntry), so a PR zip full of large non-bc files
        // costs no retained memory. At most one exact + one fallback
        // candidate are held, each under the uncompressed cap; once
        // an exact candidate is held the fallback is dropped and no
        // further candidate is read.
        var exact: Pair<String, ByteArray>? = null
        var fallback: Pair<String, ByteArray>? = null
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val base = entry.name.substringAfterLast('/')
                        val isExact = BC_FILENAME_EXACT_RE.matches(base)
                        val isFallback = !isExact &&
                            BC_FILENAME_FALLBACK_RE.matches(base)
                        if ((isExact && exact == null) ||
                            (isFallback && exact == null && fallback == null)
                        ) {
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val read = zip.read(buf)
                                if (read < 0) break
                                total += read
                                require(
                                    total <= NseBhavcopyParser.MAX_UNCOMPRESSED_BYTES,
                                ) {
                                    "NSE PR zip entry '${entry.name}' exceeds " +
                                        "uncompressed safety limit."
                                }
                                out.write(buf, 0, read)
                            }
                            if (isExact) {
                                exact = base to out.toByteArray()
                                fallback = null
                            } else {
                                fallback = base to out.toByteArray()
                            }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("Corrupt NSE PR zip archive: ${e.message}", e)
        }
        val target = exact ?: fallback ?: throw IllegalArgumentException(
            "NSE PR zip archive does not contain a bc*.csv corporate-action file.",
        )
        // utf-8-sig, errors=replace (oracle decode).
        val text = target.second.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        return target.first to text
    }

    internal data class BcLine(
        val symbol: String,
        val series: String,
        val purpose: String,
        val exDate: String?,
        val recordDate: String?,
    )

    /** Throws loudly if required headers are missing. */
    internal fun readBcLines(text: String): List<BcLine> {
        val records = csvRecords(text)
        require(records.isNotEmpty() && records.first().isNotEmpty()) {
            "NSE bc CSV is empty or missing header row."
        }
        val header = records.first()
        // DictReader: duplicate header names, last column wins.
        val headerMap = HashMap<String, Int>()
        for ((i, col) in header.withIndex()) {
            headerMap[col.pyStrip().uppercase(Locale.ROOT)] = i
        }
        val symbolCol = headerMap["SYMBOL"]
        val seriesCol = headerMap["SERIES"]
        val purposeCol = headerMap["PURPOSE"]
        val exDtCol = headerMap["EX_DT"] ?: headerMap["EX_DATE"] ?: headerMap["EXDATE"]
        val recDtCol = headerMap["RECORD_DT"] ?: headerMap["RECORD_DATE"]
        val missing = listOfNotNull(
            if (symbolCol == null) "SYMBOL" else null,
            if (seriesCol == null) "SERIES" else null,
            if (purposeCol == null) "PURPOSE" else null,
            if (exDtCol == null) "EX_DT" else null,
        )
        require(missing.isEmpty()) {
            "NSE bc CSV is missing required column(s): ${missing.joinToString(", ")}. " +
                "NSE may have changed the PR file layout."
        }
        val out = ArrayList<BcLine>()
        for (raw in records.drop(1)) {
            if (raw.isEmpty()) continue // DictReader skips blank lines
            fun cell(idx: Int?): String? = idx?.let { raw.getOrNull(it) }
            val symbol = (cell(symbolCol) ?: "").pyStrip().uppercase(Locale.ROOT)
            val series = (cell(seriesCol) ?: "").pyStrip().uppercase(Locale.ROOT)
            val purpose = (cell(purposeCol) ?: "").pyCollapseWhitespace()
            if (symbol.isEmpty() || purpose.isEmpty()) continue
            if (series !in ALLOWED_EQUITY_SERIES) continue
            out += BcLine(symbol, series, purpose, cell(exDtCol), cell(recDtCol))
        }
        return out
    }

    /**
     * Structural rows from bc text. Repeated series are NOT collapsed
     * before bundle-date ISIN matching (oracle).
     */
    fun parseNseBcCsv(text: String, tradeDate: LocalDate): List<NseBcRow> {
        val out = ArrayList<NseBcRow>()
        for (line in readBcLines(text)) {
            if (isPurelyRoutinePurpose(line.purpose)) continue
            val exDate = parseNseCaDate(line.exDate)
            val recordDate = parseNseCaDate(line.recordDate)
            val dated = exDate ?: recordDate ?: continue
            out += NseBcRow(
                tradeDate = tradeDate,
                symbol = line.symbol,
                series = line.series,
                exDate = dated,
                recordDate = recordDate,
                rawPurpose = line.purpose,
                eventCategory = classifyNsePurpose(line.purpose),
                exDateFromRecordDate = exDate == null,
            )
        }
        return out
    }

    /**
     * Dividends in bc text, once per series, plus what couldn't be
     * read. A row with an unreadable date is left out and reported,
     * not raised, so it can't hold back the day's splits.
     */
    fun parseNseDividends(text: String): Pair<List<DividendRow>, String?> {
        val rows = ArrayList<DividendRow>()
        val unreadable = ArrayList<String>()
        for (line in readBcLines(text)) {
            if (!DividendAnnouncements.isDividendPurpose(line.purpose)) continue
            val exDate: LocalDate?
            val recordDate: LocalDate?
            try {
                exDate = parseNseCaDate(line.exDate)
                recordDate = parseNseCaDate(line.recordDate)
            } catch (e: IllegalArgumentException) {
                unreadable += line.symbol
                continue
            }
            if (exDate != null || recordDate != null) {
                rows += DividendRow(line.symbol, exDate, recordDate, line.purpose)
            }
        }
        if (unreadable.isEmpty()) return rows to null
        return rows to "${unreadable.size} dividend row(s) with an unreadable date, " +
            "first ${unreadable.first()}"
    }

    /**
     * The shares in one day's price file, by symbol (oracle _DayShares).
     * [find] returns the row and how it matched; a share can move
     * between series such as EQ and BE.
     */
    class DayShares(rows: List<BhavcopyRow>) {
        private val bySeries: Map<Pair<String, String>, BhavcopyRow> =
            rows.associateBy { it.symbol to it.series }
        private val bySymbol: Map<String, Map<String, BhavcopyRow>> = run {
            val map = HashMap<String, LinkedHashMap<String, BhavcopyRow>>()
            for (r in rows) {
                if (r.series in ALLOWED_EQUITY_SERIES) {
                    val isin = r.isin ?: continue
                    map.getOrPut(r.symbol) { LinkedHashMap() }
                        .putIfAbsent(isin, r)
                }
            }
            map
        }

        /** Every ISIN the share had that day, in any allowed series. */
        fun isins(symbol: String): Set<String> =
            bySymbol[symbol]?.keys?.toSet() ?: emptySet()

        fun find(symbol: String, series: String): Pair<BhavcopyRow, String>? {
            bySeries[symbol to series]?.let { return it to "bundle_bhavcopy_exact" }
            val sameSymbol = bySymbol[symbol]?.values?.toList() ?: emptyList()
            return if (sameSymbol.size == 1) {
                sameSymbol.first() to "bundle_bhavcopy_symbol"
            } else {
                null
            }
        }
    }
}

/** Dividend amount reading: transliteration of dividend_announcements.py. */
object DividendAnnouncements {
    private const val KIND = """(?:INTERIM|INT|NT|FINAL|FIN|SPECIAL|SPL|SP|ANNUAL|ANN)"""
    private const val DIVIDEND = """(?:$KIND?[\s.-]*DIV(?:IDEND)?|$KIND\s*DV)"""
    private const val RUPEES = """R[SE]\.?\s*(\d+(?:\.\d+)?)(?:\s*/-)?"""
    private const val PER_SHARE = """(?:\s*PER\s*SH(?:ARE)?)?"""

    private val IS_DIVIDEND_RE = Regex("""(?<![A-Z])$DIVIDEND(?=[^A-Z]|R[SE]|SP|$)""")
    private val ONE_RE = Regex("""$DIVIDEND[\s-]*$RUPEES$PER_SHARE""")
    private val TWO_TOGETHER_RE = Regex(
        """$DIVIDEND\s*/?\s*$DIVIDEND[\s-]*$RUPEES\s*[&/]\s*$RUPEES$PER_SHARE""",
    )
    private val BETWEEN_DIVIDENDS_RE = Regex(
        """(?:\s*[&/+,]\s*|(?<=[\dH])\s+)(?=$DIVIDEND)""",
    )
    private val RUPEES_RE = Regex(RUPEES)
    private val DIVIDEND_RE = Regex(DIVIDEND)

    /** True when the words name a dividend, unless only as a percentage. */
    fun isDividendPurpose(purpose: String): Boolean {
        val text = purpose.uppercase(Locale.ROOT)
        if (!IS_DIVIDEND_RE.containsMatchIn(text)) return false
        return "%" !in text || RUPEES_RE.containsMatchIn(text)
    }

    /**
     * Rupees per share, or null unless every part is clear. Two
     * dividends are added only when each has its own rupee amount.
     */
    fun dividendPerShare(purpose: String): BigDecimal? {
        val text = purpose.uppercase(Locale.ROOT).pyStrip()
        val together = TWO_TOGETHER_RE.matchEntire(text)
        val amounts: List<BigDecimal>
        if (together != null) {
            amounts = listOf(
                BigDecimal(together.groupValues[1]),
                BigDecimal(together.groupValues[2]),
            )
        } else {
            val parts = BETWEEN_DIVIDENDS_RE.split(text)
                .map { ONE_RE.matchEntire(it) }
            amounts = parts.mapNotNull { it?.groupValues?.get(1)?.let(::BigDecimal) }
            if (amounts.size != parts.size) return null
        }
        return if (amounts.all { it.signum() != 0 }) {
            amounts.fold(BigDecimal.ZERO, BigDecimal::add)
        } else {
            null
        }
    }

    /** Whether every dividend in the row is interim (no shareholder vote). */
    fun allInterim(purpose: String): Boolean {
        val text = purpose.uppercase(Locale.ROOT)
        val kinds = DIVIDEND_RE.findAll(text).map { it.value }.toList()
        return kinds.isNotEmpty() &&
            kinds.all { it.startsWith("INT") || it.startsWith("NT") } &&
            !Regex("FIN|ANN|SP").containsMatchIn(text)
    }
}
