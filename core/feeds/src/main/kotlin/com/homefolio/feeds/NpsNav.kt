package com.homefolio.feeds

import java.util.Locale

import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

/**
 * NPS scheme NAVs from the Protean CRA daily bulk file.
 *
 * Port of Chavanni `core/feeds/nps.py`. Terms note, inherited from
 * Chavanni's reading: the Protean terms include clauses against copying
 * the information onto a networked computer and about use in a networked
 * environment, which do not clearly permit automatic fetching — so this
 * source is OFF by default after consent ([FeedSource.NPS_NAV]) and only
 * runs when the user explicitly switches it on. The file itself is the
 * same public ZIP for everyone and carries no personal data.
 *
 * The ZIP holds `NAV_File_DDMMYYYY.out`, comma-separated, six columns:
 * `NAV date (MM/DD/YYYY), PFM ID, PFM name, scheme ID, scheme name, NAV`.
 * Parsing is strict: a malformed ZIP or row refuses the whole file before
 * anything is written, so a bad file changes nothing.
 */
data class NpsNavRow(
    val navDate: LocalDate,
    val pfmId: String,
    val pfmName: String,
    val schemeCode: String,
    val schemeName: String,
    val nav: BigDecimal,
) {
    fun toPricePoint(fetchedAt: Instant): PricePoint =
        PricePoint(schemeCode, nav, navDate, fetchedAt, FeedSource.NPS_NAV)
}

object NpsNavParser {
    const val MAX_ZIP_BYTES: Int = 5 * 1024 * 1024
    const val MAX_UNCOMPRESSED_BYTES: Long = 5L * 1024 * 1024
    const val MAX_LOOKBACK_DAYS: Int = 7

    private val NAV_FILE_RE = Regex("^NAV_File_(\\d{2})(\\d{2})(\\d{4})\\.out$", RegexOption.IGNORE_CASE)
    private val ROW_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/uuuu", Locale.ROOT)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)

    /** Weekday candidate dates, newest first, within the lookback window. */
    fun candidateDates(today: LocalDate): List<LocalDate> =
        (0..MAX_LOOKBACK_DAYS).map { today.minusDays(it.toLong()) }
            .filter { it.dayOfWeek.value < 6 }

    /**
     * Newest row per scheme code (case-insensitive, Locale.ROOT):
     * a file repeats an earlier NAV beside the new one for some
     * schemes, so last-row-wins (`associateBy`) can price from the
     * stale row. Ties keep the first row seen.
     */
    fun latestByScheme(rows: List<NpsNavRow>): Map<String, NpsNavRow> {
        val best = LinkedHashMap<String, NpsNavRow>()
        for (row in rows) {
            val key = row.schemeCode.uppercase(Locale.ROOT)
            val prev = best[key]
            if (prev == null || row.navDate.isAfter(prev.navDate)) {
                best[key] = row
            }
        }
        return best
    }

    fun parseZip(
        rawZip: ByteArray,
        expectedDate: LocalDate? = null,
        today: LocalDate,
    ): List<NpsNavRow> {
        require(rawZip.isNotEmpty()) { "NPS NAV ZIP is empty." }
        require(rawZip.size <= MAX_ZIP_BYTES) { "NPS NAV ZIP exceeds the size cap." }

        var memberName: String? = null
        var memberBytes: ByteArray? = null
        var memberCount = 0
        try {
        ZipInputStream(ByteArrayInputStream(rawZip)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory &&
                    !entry.name.startsWith("__MACOSX/") &&
                    entry.name.lowercase(Locale.ROOT).endsWith(".out")
                ) {
                    memberCount++
                    // Refuse a second .out without reading it into memory.
                    require(memberCount == 1) {
                        "NPS NAV ZIP must contain exactly one .out file."
                    }
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = zip.read(buf)
                        if (read < 0) break
                        total += read
                        require(total <= MAX_UNCOMPRESSED_BYTES) {
                            "NPS NAV .out file exceeds the size cap."
                        }
                        out.write(buf, 0, read)
                    }
                    // Oracle matches the filename regex against the
                    // full entry name, not the basename: a .out in a
                    // subfolder carries no filename date.
                    memberName = entry.name
                    memberBytes = out.toByteArray()
                }
                entry = zip.nextEntry
            }
        }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            // Corrupt/truncated ZIP (ZipException/IOException from the
            // stream) refuses the file the same way a bad row does,
            // never as a raw stream exception to the caller.
            throw IllegalArgumentException(
                "NPS NAV ZIP could not be read (${e.message}).", e,
            )
        }
        require(memberCount == 1 && memberBytes != null) {
            "NPS NAV ZIP must contain exactly one .out file."
        }

        var effectiveExpected = expectedDate
        val fileMatch = NAV_FILE_RE.matchEntire(memberName.orEmpty())
        if (fileMatch != null) {
            val (dd, mm, yyyy) = fileMatch.destructured
            val filenameDate = runCatching {
                LocalDate.of(yyyy.toInt(), mm.toInt(), dd.toInt())
                    .takeIf { it.year >= 1 }
                    ?: throw IllegalArgumentException("year 0")
            }.getOrElse {
                throw IllegalArgumentException("NPS NAV .out filename has an invalid date.")
            }
            require(expectedDate == null || filenameDate == expectedDate) {
                "NPS NAV ZIP filename date does not match the requested file date."
            }
            if (effectiveExpected == null) effectiveExpected = filenameDate
        }

        // utf-8-sig, strict (oracle): malformed bytes refuse the file.
        val text = try {
            decodeUtf8Strict(memberBytes!!).removePrefix("\uFEFF")
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("NPS NAV .out file is not valid UTF-8.", e)
        }
        var lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        // Oracle pops exactly one trailing empty line; a second blank
        // line is a row with 0 columns and refuses the file.
        if (lines.isNotEmpty() && lines.last().isEmpty()) lines = lines.dropLast(1)
        require(lines.isNotEmpty()) { "NPS NAV .out file is empty." }

        val rows = ArrayList<NpsNavRow>()
        val seen = HashMap<Pair<String, LocalDate>, BigDecimal>()
        // csv.reader(strict=True) over the joined lines: quoted
        // fields may span lines; a blank line yields 0 columns.
        val records = try {
            csvRecords(lines.joinToString("\n"), strict = true)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(
                "NPS NAV file could not be parsed (${e.message}).", e,
            )
        }
        for ((index, cells) in records.withIndex()) {
            val lineNo = index + 1
            val row = parseRow(cells, lineNo, effectiveExpected, today)
            val key = row.schemeCode to row.navDate
            val prev = seen[key]
            if (prev != null) {
                require(prev.compareTo(row.nav) == 0) {
                    "NPS NAV line $lineNo: conflicting duplicate NAV for ${row.schemeCode}."
                }
                continue
            }
            seen[key] = row.nav
            rows += row
        }
        require(rows.isNotEmpty()) { "NPS NAV file has no rows." }
        checkNavDates(rows, effectiveExpected)
        return rows
    }

    private fun parseRow(
        cells: List<String>,
        lineNo: Int,
        expectedDate: LocalDate?,
        today: LocalDate,
    ): NpsNavRow {
        require(cells.size == 6) {
            "NPS NAV line $lineNo: expected 6 columns, got ${cells.size}."
        }
        val trimmed = cells.map { it.pyStrip() }
        val rawDate = trimmed[0]
        val pfmId = trimmed[1]
        val pfmNameRaw = trimmed[2]
        val schemeCode = trimmed[3]
        val schemeNameRaw = trimmed[4]
        val rawNav = trimmed[5]
        val navDate = runCatching { LocalDate.parse(rawDate, ROW_DATE) }
            .getOrNull()?.takeIf { it.year >= 1 }
            ?: throw IllegalArgumentException(
                "NPS NAV line $lineNo: invalid NAV date '$rawDate'.",
            )
        require(!navDate.isAfter(today)) {
            "NPS NAV line $lineNo: NAV date '$rawDate' is in the future."
        }
        // Older rows are normal (a manager repeats an earlier NAV
        // beside the new ones); only a date AFTER the file date is
        // refused here. checkNavDates bounds the span.
        require(expectedDate == null || !navDate.isAfter(expectedDate)) {
            "NPS NAV line $lineNo: date '$rawDate' is after the file date " +
                "${expectedDate?.format(ROW_DATE)}."
        }
        require(pfmId.startsWith("PFM") && pfmId.drop(3).all { it.isDigit() } &&
            pfmId.length > 3) {
            "NPS NAV line $lineNo: invalid PFM ID '$pfmId'."
        }
        val pfmName = cleanName(pfmNameRaw, 120)
            ?: throw IllegalArgumentException(
                "NPS NAV line $lineNo: pension fund manager name is missing or invalid.",
            )
        require(schemeCode.isNotEmpty() && schemeCode.any { it.isDigit() } &&
            schemeCode.length <= 32) {
            "NPS NAV line $lineNo: invalid scheme code '$schemeCode'."
        }
        val schemeName = cleanName(schemeNameRaw, 200)
            ?: throw IllegalArgumentException(
                "NPS NAV line $lineNo: scheme name is missing or invalid.",
            )
        val nav = parseEventDecimalOrNull(rawNav)
            ?: throw IllegalArgumentException(
                "NPS NAV line $lineNo: invalid NAV '$rawNav'.",
            )
        require(nav.signum() > 0) { "NPS NAV line $lineNo: NAV must be greater than zero." }
        return NpsNavRow(
            navDate = navDate,
            pfmId = pfmId.uppercase(Locale.ROOT),
            pfmName = pfmName,
            schemeCode = schemeCode.uppercase(Locale.ROOT),
            schemeName = schemeName,
            nav = nav,
        )
    }

    /**
     * Collapse whitespace; reject control characters and over-long
     * names. Code-point based, like the oracle: an astral character
     * (surrogate pair in UTF-16) is judged by its real Unicode
     * category, not as two SURROGATE chars, and the length cap
     * counts code points, not UTF-16 units.
     */
    private fun cleanName(raw: String, maxLength: Int): String? {
        // Oracle _has_control_chars: any Unicode category C char.
        var i = 0
        while (i < raw.length) {
            val cp = Character.codePointAt(raw, i)
            if (Character.getType(cp) in CONTROL_TYPES) return null
            i += Character.charCount(cp)
        }
        val text = raw.pyCollapseWhitespace()
        if (text.isEmpty() ||
            Character.codePointCount(text, 0, text.length) > maxLength
        ) {
            return null
        }
        return text
    }

    private val CONTROL_TYPES: Set<Int> = setOf(
        Character.CONTROL.toInt(), Character.FORMAT.toInt(),
        Character.SURROGATE.toInt(), Character.PRIVATE_USE.toInt(),
        Character.UNASSIGNED.toInt(),
    )

    /**
     * Refuse a file with no NAV for its own day, or one from long
     * before it (oracle _check_nav_dates).
     */
    private fun checkNavDates(rows: List<NpsNavRow>, fileDate: LocalDate?) {
        val newest = rows.maxOf { it.navDate }
        require(fileDate == null || newest == fileDate) {
            "NPS NAV file has no NAV for its own date ${fileDate?.format(ROW_DATE)}."
        }
        val oldest = rows.minOf { it.navDate }
        require(
            java.time.temporal.ChronoUnit.DAYS.between(oldest, newest) <=
                MAX_LOOKBACK_DAYS,
        ) {
            "NPS NAV file has a NAV dated ${oldest.format(ROW_DATE)}, more than " +
                "$MAX_LOOKBACK_DAYS days before the file's date."
        }
    }
}
