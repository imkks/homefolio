package com.homefolio.feeds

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
    private val ROW_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")
    private val PLAIN_DECIMAL = Regex("^\\d{1,15}(\\.\\d{1,8})?$")

    /** Weekday candidate dates, newest first, within the lookback window. */
    fun candidateDates(today: LocalDate): List<LocalDate> =
        (0..MAX_LOOKBACK_DAYS).map { today.minusDays(it.toLong()) }
            .filter { it.dayOfWeek.value < 6 }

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
        ZipInputStream(ByteArrayInputStream(rawZip)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val baseName = entry.name.substringAfterLast('/')
                if (!entry.isDirectory &&
                    !entry.name.startsWith("__MACOSX/") &&
                    baseName.lowercase().endsWith(".out")
                ) {
                    memberCount++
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
                    memberName = baseName
                    memberBytes = out.toByteArray()
                }
                entry = zip.nextEntry
            }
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
            }.getOrElse {
                throw IllegalArgumentException("NPS NAV .out filename has an invalid date.")
            }
            require(expectedDate == null || filenameDate == expectedDate) {
                "NPS NAV ZIP filename date does not match the requested file date."
            }
            if (effectiveExpected == null) effectiveExpected = filenameDate
        }

        val text = memberBytes!!.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val lines = text.replace("\r\n", "\n").replace('\r', '\n')
            .split("\n").dropLastWhile { it.isEmpty() }
        require(lines.isNotEmpty() && lines.any { it.isNotBlank() }) {
            "NPS NAV .out file is empty."
        }

        val rows = ArrayList<NpsNavRow>()
        val seen = HashMap<Pair<String, LocalDate>, BigDecimal>()
        for ((index, line) in lines.withIndex()) {
            val lineNo = index + 1
            val cells = NseBhavcopyParser.splitCsv(line)
            val row = parseRow(cells, lineNo, effectiveExpected, today)
            require(rows.isEmpty() || row.navDate == rows.first().navDate) {
                "NPS NAV line $lineNo: a daily file must carry one NAV date."
            }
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
        val trimmed = cells.map { it.trim() }
        val rawDate = trimmed[0]
        val pfmId = trimmed[1]
        val pfmNameRaw = trimmed[2]
        val schemeCode = trimmed[3]
        val schemeNameRaw = trimmed[4]
        val rawNav = trimmed[5]
        val navDate = runCatching { LocalDate.parse(rawDate, ROW_DATE) }.getOrElse {
            throw IllegalArgumentException(
                "NPS NAV line $lineNo: invalid NAV date '$rawDate'.",
            )
        }
        require(!navDate.isAfter(today)) {
            "NPS NAV line $lineNo: NAV date '$rawDate' is in the future."
        }
        require(expectedDate == null || navDate == expectedDate) {
            "NPS NAV line $lineNo: date '$rawDate' does not match the requested file date."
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
        require(PLAIN_DECIMAL.matches(rawNav)) {
            "NPS NAV line $lineNo: invalid NAV '$rawNav'."
        }
        val nav = BigDecimal(rawNav)
        require(nav.signum() > 0) { "NPS NAV line $lineNo: NAV must be greater than zero." }
        return NpsNavRow(
            navDate = navDate,
            pfmId = pfmId.uppercase(),
            pfmName = pfmName,
            schemeCode = schemeCode.uppercase(),
            schemeName = schemeName,
            nav = nav,
        )
    }

    /** Collapse whitespace; reject control characters and over-long names. */
    private fun cleanName(raw: String, maxLength: Int): String? {
        if (raw.any { it.isISOControl() }) return null
        val text = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (text.isEmpty() || text.length > maxLength) return null
        return text
    }
}
