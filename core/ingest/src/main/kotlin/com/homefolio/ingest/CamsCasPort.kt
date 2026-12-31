package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.math.abs

/**
 * CAMS / KFintech CAS — line-by-line transliteration of the pinned
 * casparser extraction/classification Chavanni delegates to, following
 * the CdslCas.kt pattern/citation style.
 *
 * Oracle (read-only): Chavanni @82c60bf `cas_pdf.py` delegates MF CAS
 * to casparser (`read_cas_pdf`, cas_pdf.py:868) and converts its dict
 * in `_parse_mf_cas` (cas_pdf.py:910-1383). Pinned casparser source:
 * `parsers/cams_detailed.py` (1033 lines), `parsers/cams_summary.py`
 * (579), `parsers/_classify.py` (165), `parsers/extract.py` (408),
 * `parsers/detect.py` (98), `parsers/_investor.py` (192),
 * `parsers/pageobj.py` (466, depository atoms — CdslCas.kt),
 * `enums.py`, `types.py`. Citations below are casparser file:line
 * unless prefixed cas_pdf.py / preview.py.
 *
 * Geometry seam: casparser consumes per-glyph `Char`s (extract.py:98)
 * from PDFium page objects. PdfBox-Android gives Homefolio word-box
 * atoms ([CasPositionedAtom]: baseline y top-down, x0/x1, height,
 * font) via PdfBoxTextExtractor. Column assignment therefore buckets
 * word pieces (interpolated x inside a multi-word atom) by midpoint
 * instead of glyphs; every template rule, regex, threshold and check
 * order is otherwise transliterated. Classified geometry remainder:
 *  - per-glyph pitch (`cams_summary.py:245-341` `_fits_pitch` /
 *    `_number_start`): a summary number wider than its 42pt zone is
 *    assigned whole by its last glyph's column (the run[-1] rule,
 *    cams_summary.py:344-356) but pitch-based rejection of a
 *    neighbouring cell's trailing digits cannot run on word boxes;
 *  - char-origin baseline vs bbox top (extract.py:40-45): PdfBox
 *    yDirAdj is the baseline, so this one actually matches;
 *  - overlay dedup is atom-level in both (extract.py:309-359).
 *
 * Documented divergences (library/model, not logic):
 *  - `isin_search` / MFISIN enrichment (`_isin.py`, cas_pdf.py:1003
 *    MFISINDb): no on-device ISIN DB. Only the printed inline ISIN is
 *    kept; amfi/type/ETF/plan-option enrichment is absent and the row
 *    is identified by printed ISIN or name/folio, as in casparser
 *    when its DB also misses.
 *  - `_investor.py` investor name/address/email/mobile: Homefolio
 *    stores no holder name/address; only the masked PAN + a
 *    non-reversible PAN identity hash leave the parser. The folio
 *    holder-name line is still recognised (cams_detailed.py:489-517)
 *    so it cannot pollute the scheme header.
 *  - Nominees are parsed (cams_detailed.py:660-670) but not stored.
 *  - TXN_MAP (cas_pdf.py:56-73) BONUS->BUY / SEGREGATION->SEGREGATION
 *    become TxType.CORPORATE_ACTION here, exactly as the heuristic
 *    classifier emits, so IngestLedgerMapper's mfRawType special
 *    cases (nil-cost bonus lot, segregation transfer) apply to both
 *    paths identically.
 *  - MISC rows cas_pdf.py:1083-1084 drops (administrative
 *    entries: address/KRA updates, nominee registration, bare
 *    cancelled — _classify.py:92-100 units-null -> MISC) are
 *    auto-excluded counted-skipped in MfCasStaged.emit, never
 *    NeedsReview rows; a figure-less UNKNOWN likewise. TDS and
 *    a figured UNKNOWN stay visible as type=null
 *    non-committable review copies (TDS is a tax credit, not an
 *    expense/CHARGE; flagged decision for Keshav/Shantanu).
 *    Emit drops (negative/zero dividend, zero-unit) are mirrored
 *    in MfCasStaged as non-committable review copies.
 *  - A printed ISIN failing its Luhn check digit is kept (printed
 *    identity) but caps confidence at 0.6 with a warning, exactly
 *    as the generic Cas.kt path does; casparser/oracle do not
 *    check-digit-validate the inline ISIN.
 *  - Folio/PAN identity is a SHA-256 hash (display stays masked);
 *    Chavanni stores the raw folio/PAN server-side. Leading zeros
 *    are preserved and spaced digit groups are NOT merged:
 *    casparser's FOLIO_LINE_RE captures one digit group
 *    (cams_detailed.py:223-235), so "012345678" != "12345678" and
 *    "1234 5678" is folio 1234, not 12345678.
 *  - Summary folios key on (amc, folio) like detailed
 *    (cams_detailed.py:758-761); cams_summary.py:496 keys on folio
 *    alone, which merges one folio number across AMCs — the
 *    detailed rule wins (cas_pdf.py:976 account_key mf_folio+amc).
 *
 * The old heuristic parser (MutualFundCasParser in Cas.kt) is the
 * fallback only: StatementImport tries this port first whenever
 * positioned atoms exist, labels heuristic rows
 * parserPath=heuristic-fallback, and scores them below this path.
 */

/** One PdfBox word-box atom. [baselineY] is top-down (PdfBox yDirAdj). */
data class CasPositionedAtom(
    val page: Int,
    val baselineY: Float,
    val x0: Float,
    val x1: Float,
    val height: Float = 8f,
    val text: String,
    val fontName: String = "",
    val isVertical: Boolean = false,
)

/** preview.py:191-240 refusal, as a typed core exception. */
class CasRefusalException(message: String) :
    Exception(maskPansInText(message))

// ---------------------------------------------------------------------------
// Identity hashes (non-reversible; display stays masked)
// ---------------------------------------------------------------------------

private fun sha256Hex(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * accounts.py:168-171 normalize_folio (collapse whitespace, spaces
 * around '/'), with leading zeros preserved and spaced digit groups
 * left spaced — see file header.
 */
internal fun normalizeFolioPreservingZeros(folio: String): String =
    folio.replace(Regex("""\s+"""), " ").trim()
        .replace(Regex("""\s*/\s*"""), "/")
        .uppercase()

/** cas_pdf.py:201-205 _normalize_amc. */
internal fun normalizeAmcName(amc: String?): String {
    val collapsed = (amc ?: "").replace(Regex("""\s+"""), " ").trim()
    return if (collapsed.isEmpty() || collapsed.uppercase() == "UNKNOWN") {
        "Mutual Fund"
    } else {
        collapsed
    }
}

/**
 * Account identity hash for an MF folio: AMC + folio identity
 * (cas_pdf.py:976 account_key("mf_folio", amc, folio_no)), hashed so
 * the raw folio never leaves the parser. 32 hex chars (128 bits).
 */
internal fun mfFolioIdentityHash(amc: String?, folioRaw: String?): String? {
    val folio = folioRaw?.let(::normalizeFolioPreservingZeros)
        ?.takeIf { it.isNotEmpty() } ?: return null
    // Canonical AMC key: spelling variants of one fund house
    // are one folio account (see canonicalAmcKey).
    val amcKey = canonicalAmcKey(normalizeAmcName(amc))
    return sha256Hex("homefolio:mf-folio:$amcKey|$folio").take(32)
}

/**
 * Pre-canonical-AMC folio hash, emitted alongside the current
 * hash so the resolver can still recognise accounts created
 * by older builds (label suffix) instead of splitting them.
 */
internal fun mfFolioIdentityHashLegacy(
    amc: String?,
    folioRaw: String?,
): String? {
    val folio = folioRaw?.let(::normalizeFolioPreservingZeros)
        ?.takeIf { it.isNotEmpty() } ?: return null
    val amcKey = normalizeAmcName(amc).lowercase()
    return sha256Hex("homefolio:mf-folio:$amcKey|$folio").take(32)
}

/** PAN identity hash; [panRaw] is hashed immediately, never stored. */
internal fun holderIdentityHash(panRaw: String?): String? {
    val pan = panRaw?.trim()?.uppercase()
        ?.replace(Regex("""[\s.\-]"""), "")
        ?.takeIf { Regex("""^[A-Z]{5}[0-9]{4}[A-Z]$""").matches(it) }
        ?: return null
    return sha256Hex("homefolio:pan:$pan").take(32)
}

// ---------------------------------------------------------------------------
// preview.py:191-240 out-of-range / long-field refusal (CAS scope)
// ---------------------------------------------------------------------------

/** models.py:18 MAX_FIELD_CHARS. */
internal const val CAS_MAX_FIELD_CHARS = 300

/**
 * mutations.py:1183-1195 number_range_problem: finite, at most
 * MAX_INTEGER_DIGITS=15 digits before the decimal point
 * (adjusted() >= 15), exponent not below -60.
 */
internal fun casNumberRangeProblem(value: BigDecimal): String? {
    if (value.signum() == 0) return null
    val adjusted = value.precision() - value.scale() - 1
    if (adjusted >= 15) {
        return "is too large (at most 15 digits before the decimal point)"
    }
    if (value.scale() > 60) return "has too many decimal places"
    return null
}

/**
 * preview.py:191-202 _refuse_long_names + 205-240
 * _refuse_out_of_range_numbers, scoped to MF CAS results. Throws
 * [CasRefusalException]; nothing from the statement is committable.
 */
internal fun refuseOutOfRangeCas(result: ParseResult) {
    fun checkField(value: String?) {
        if (value != null && value.length > CAS_MAX_FIELD_CHARS) {
            throw CasRefusalException(
                "A name, symbol or account in this file has more than " +
                    "$CAS_MAX_FIELD_CHARS characters. Shorten it and try " +
                    "again. Nothing was saved.",
            )
        }
    }
    for (tx in result.transactions) {
        checkField(tx.instrument.name)
        checkField(tx.instrument.symbol)
        checkField(tx.instrument.folioMasked)
        checkField(tx.accountMasked)
        checkField(tx.rawFields["amc"])
    }
    for (holding in result.holdings) {
        checkField(holding.instrument.name)
        checkField(holding.instrument.symbol)
        checkField(holding.instrument.folioMasked)
        checkField(holding.accountMasked)
        checkField(holding.rawFields["amc"])
    }
    fun checkNumber(label: String, value: BigDecimal?, where: String) {
        val problem = value?.let(::casNumberRangeProblem) ?: return
        throw CasRefusalException(
            "The $label for $where $problem. Check that row in the " +
                "file and try again. Nothing was saved.",
        )
    }
    for (tx in result.transactions) {
        val where = "a scheme on ${tx.tradeDate}"
        checkNumber("quantity", tx.quantity, where)
        checkNumber("price", tx.price, where)
        checkNumber("amount", tx.amount, where)
        checkNumber("fees", tx.charges, where)
        tx.rawFields["stt"]?.let(::parseDecimal)?.let {
            checkNumber("STT", it, where)
        }
    }
    for (holding in result.holdings) {
        val where = "a scheme on ${holding.asOfDate}"
        checkNumber("reported units", holding.quantity, where)
        checkNumber("reported value", holding.currentValue, where)
        checkNumber("price", holding.price, where)
        checkNumber("average cost", holding.averageCost, where)
    }
    // Cancelled legs are number-checked too: an out-of-range
    // leg must refuse, never match/remove a stored row.
    for (leg in result.cancelled) {
        val where = "a cancelled leg on ${leg.tradeDate}"
        checkNumber("quantity", leg.quantity, where)
        checkNumber("amount", leg.amount, where)
    }
}

// ---------------------------------------------------------------------------
// _classify.py, verbatim
// ---------------------------------------------------------------------------

// _classify.py:33-38
private val DIVIDEND_RE = Regex(
    """(?:div\.|dividend|idcw).*?@\s*Rs\.\s*([\d\.]+)(?:\s+per\s+unit)?""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val REINVEST_RE = Regex("""reinvest""", RegexOption.IGNORE_CASE)

// _classify.py:46 STP_RE
private val STP_RE = Regex(
    """\bs\s*t\s*p\b|systematic\s+transfer""", RegexOption.IGNORE_CASE,
)

// _classify.py:53 GIFT_FOLIO_RE
private val GIFT_FOLIO_RE = Regex(
    """Folio\s+No\s*[:.]\s*(\d+)""", RegexOption.IGNORE_CASE,
)

// _classify.py:60-63 REVERSAL_RE
internal val CASPARSER_REVERSAL_RE = Regex(
    """revers(?:al|ed)|rejection|dishonoured|mismatch|""" +
        """insufficient\s+balance|payment\s+not\s+received""",
    RegexOption.IGNORE_CASE,
)

/** _classify.py:66-71 extract_gift_folio (raw; caller masks/hashes). */
internal fun casparserGiftFolio(description: String): String? =
    GIFT_FOLIO_RE.find(description)?.groupValues?.get(1)

/**
 * _classify.py:74-146 get_transaction_type, branch for branch.
 * Returns (casparser TransactionType name, dividend rate or null).
 */
internal fun casparserTransactionType(
    description: String,
    units: BigDecimal?,
): Pair<String, BigDecimal?> {
    var dividendRate: BigDecimal? = null
    val desc = description.lowercase()
    val txnType: String
    val divMatch = DIVIDEND_RE.find(desc)
    if (divMatch != null) {
        dividendRate = divMatch.groupValues[1].toBigDecimalOrNull()
        txnType = if (REINVEST_RE.containsMatchIn(desc)) {
            "DIVIDEND_REINVEST"
        } else {
            "DIVIDEND_PAYOUT"
        }
    } else if (units == null) {
        txnType = when {
            "stt" in desc -> "STT_TAX"
            "stamp" in desc -> "STAMP_DUTY_TAX"
            "tds" in desc -> "TDS_TAX"
            else -> "MISC"
        }
    } else if (units.signum() > 0) {
        txnType = when {
            "gift" in desc -> "GIFT_IN"
            CASPARSER_REVERSAL_RE.containsMatchIn(desc) -> "REVERSAL"
            "transmission" in desc -> "TRANSMISSION_IN"
            "switch" in desc || STP_RE.containsMatchIn(desc) ->
                if ("merger" in desc) "SWITCH_IN_MERGER" else "SWITCH_IN"
            "segregat" in desc -> "SEGREGATION"
            "bonus" in desc -> "BONUS"
            "sip" in desc || "systematic" in desc ||
                Regex("""instal+ment""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(desc) ||
                Regex(
                    """sys.+?invest""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
                ).containsMatchIn(desc) -> "PURCHASE_SIP"
            else -> "PURCHASE"
        }
    } else if (units.signum() < 0) {
        txnType = when {
            "gift" in desc -> "GIFT_OUT"
            CASPARSER_REVERSAL_RE.containsMatchIn(desc) -> "REVERSAL"
            "transmission" in desc -> "TRANSMISSION_OUT"
            "switch" in desc || STP_RE.containsMatchIn(desc) ->
                if ("merger" in desc) "SWITCH_OUT_MERGER" else "SWITCH_OUT"
            else -> "REDEMPTION"
        }
    } else {
        txnType = "UNKNOWN"
    }
    return txnType to dividendRate
}

/** _classify.py:149-165 get_parsed_scheme_name. */
internal fun casparserParsedSchemeName(scheme: String): String {
    var name = scheme.replace(
        Regex(
            """\((formerly|erstwhile).+?\)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ),
        "",
    ).trim()
    name = name.replace(
        Regex(
            """\((Demat|Non-Demat).*""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ),
        "",
    ).trim()
    name = name.replace(Regex("""\s+"""), " ").trim()
    return name.replace(Regex("""[^a-zA-Z0-9_)]+$"""), "").trim()
}

// ---------------------------------------------------------------------------
// extract.py atom -> line clustering (word-box adaptation)
// ---------------------------------------------------------------------------

// extract.py:56 Y_TOL, :61 Y_OVERLAY_ROW_TOL, :66 Y_OVERLAY_MIN_OFFSET,
// :71 X_OVERLAY_MIN_FRAC, :79 _NON_LATIN_FONT_KEYWORDS
private const val Y_TOL = 1.5f
private const val Y_OVERLAY_ROW_TOL = 3.0f
private const val Y_OVERLAY_MIN_OFFSET = 0.05f
private const val X_OVERLAY_MIN_FRAC = 0.5f

private fun isNonLatinFont(fontName: String): Boolean {
    val base = fontName.substringAfter('+', fontName)
    return "Mangal" in base
}

private fun stripFontSubsetPrefix(name: String): String =
    name.substringAfter('+', name)

/** extract.py:309-359 _dedupe_overlay_atoms (baseline for y_top). */
internal fun dedupeOverlayAtoms(
    atoms: List<CasPositionedAtom>,
): List<CasPositionedAtom> {
    if (atoms.size < 2) return atoms
    val sorted = atoms.withIndex().sortedBy { it.value.baselineY }
    val rows = mutableListOf<MutableList<IndexedValue<CasPositionedAtom>>>()
    var anchor: Float? = null
    for (entry in sorted) {
        val a = entry.value
        if (anchor == null || abs(a.baselineY - anchor!!) > Y_OVERLAY_ROW_TOL) {
            rows += mutableListOf(entry)
            anchor = a.baselineY
        } else {
            rows.last() += entry
        }
    }
    val drop = mutableSetOf<Int>()
    for (row in rows) {
        if (row.size < 2) continue
        val medianY = row.map { it.value.baselineY }.sorted()[row.size / 2]
        for (ii in row.indices) {
            val (oi, ai) = row[ii]
            if (oi in drop) continue
            for (jj in ii + 1 until row.size) {
                val (oj, aj) = row[jj]
                if (oj in drop) continue
                val fontI = stripFontSubsetPrefix(ai.fontName)
                val fontJ = stripFontSubsetPrefix(aj.fontName)
                if (fontI.isEmpty() || fontI != fontJ) continue
                val xo = minOf(ai.x1, aj.x1) - maxOf(ai.x0, aj.x0)
                if (xo <= 0) continue
                val narrower = minOf(ai.x1 - ai.x0, aj.x1 - aj.x0)
                if (narrower <= 0 || xo / narrower < X_OVERLAY_MIN_FRAC) continue
                val dy = abs(ai.baselineY - aj.baselineY)
                if (dy < Y_OVERLAY_MIN_OFFSET) continue
                drop += if (abs(ai.baselineY - medianY) >
                    abs(aj.baselineY - medianY)
                ) {
                    oi
                } else {
                    oj
                }
            }
        }
    }
    return atoms.filterIndexed { i, _ -> i !in drop }
}

internal data class CasLine(
    val page: Int,
    var baseline: Float,
    val atoms: MutableList<CasPositionedAtom> = mutableListOf(),
) {
    /** extract.py:115-130 Line.text (word atoms for glyphs). */
    val text: String
        get() {
            val sorted = atoms.sortedBy { it.x0 }
            if (sorted.isEmpty()) return ""
            val heights = sorted.map { it.height }.sorted()
            val hMed = heights[heights.size / 2]
            val gap = maxOf(1.5f, 0.6f * hMed)
            val out = StringBuilder()
            var prevX1: Float? = null
            for (atom in sorted) {
                if (prevX1 != null && atom.x0 - prevX1!! > gap) out.append(' ')
                out.append(atom.text)
                prevX1 = atom.x1
            }
            return out.toString()
        }
}

internal data class CasPage(val number: Int, val lines: List<CasLine>)

/**
 * extract.py:362-408 _cluster_into_lines + the atom filters of
 * _walk_page_atoms (vertical watermark, Mangal overlay).
 */
internal fun clusterAtomsIntoPages(
    positionedPages: List<List<CasPositionedAtom>>,
): List<CasPage> = positionedPages.mapIndexed { pageIndex, rawAtoms ->
    val atoms = dedupeOverlayAtoms(
        rawAtoms.filter {
            it.text.isNotBlank() && !it.isVertical &&
                !isNonLatinFont(it.fontName) && it.x1 > it.x0
        },
    )
    val lines = mutableListOf<CasLine>()
    for (atom in atoms.sortedBy { it.baselineY }) {
        val last = lines.lastOrNull()
        if (last != null && abs(atom.baselineY - last.baseline) <= Y_TOL) {
            last.atoms += atom
            val n = last.atoms.size
            last.baseline = (last.baseline * (n - 1) + atom.baselineY) / n
        } else {
            lines += CasLine(pageIndex + 1, atom.baselineY, mutableListOf(atom))
        }
    }
    CasPage(pageIndex + 1, lines)
}

/** Word pieces of an atom with x interpolated by character span. */
private fun wordPieces(atom: CasPositionedAtom): List<CasPositionedAtom> {
    val text = atom.text
    if (' ' !in text.trim()) return listOf(atom)
    val pieces = mutableListOf<CasPositionedAtom>()
    val width = atom.x1 - atom.x0
    var searchFrom = 0
    for (word in text.split(Regex("""\s+""")).filter { it.isNotEmpty() }) {
        val at = text.indexOf(word, searchFrom).coerceAtLeast(0)
        val x0 = atom.x0 + width * at / text.length.coerceAtLeast(1)
        val x1 = atom.x0 + width * (at + word.length) /
            text.length.coerceAtLeast(1)
        pieces += atom.copy(x0 = x0, x1 = maxOf(x1, x0 + 0.1f), text = word)
        searchFrom = at + word.length
    }
    return pieces.ifEmpty { listOf(atom) }
}

// ---------------------------------------------------------------------------
// cams_detailed.py columns
// ---------------------------------------------------------------------------

// cams_detailed.py:63-65, :98 HEADER_WINDOW_Y, :185 NUMERIC_ZONE_WIDTH
private val TXN_HEADER_LABELS = setOf(
    "Date", "Transaction", "Amount", "Units", "Price", "Unit",
    "Balance", "NAV",
)
private const val TXN_MIN_HITS = 4
private const val HEADER_WINDOW_Y = 15.0f
private const val NUMERIC_ZONE_WIDTH = 55.0f

private val ALIGN = mapOf(
    "Date" to "left", "Transaction" to "left", "Amount" to "right",
    "Units" to "right", "Price" to "right", "Unit Balance" to "right",
    "NAV" to "right",
)

internal data class CasColumn(
    val label: String,
    val xLo: Float,
    val xHi: Float,
    val alignment: String,
)

/** cams_detailed.py:83-94 _words_on_line (word atoms; min_gap 1.5). */
private fun wordsOnLine(line: CasLine): List<CasPositionedAtom> =
    line.atoms.flatMap(::wordPieces).sortedBy { it.x0 }

/** cams_detailed.py:149-168 _build_columns. */
private fun buildColumns(words: List<CasPositionedAtom>): List<CasColumn> {
    val cols = mutableListOf<CasColumn>()
    for (word in words) {
        if (word.text == "Unit" && words.any { it.text == "Balance" }) {
            for (other in words) {
                if (other.text == "Balance" &&
                    abs((other.x0 + other.x1) / 2 - (word.x0 + word.x1) / 2) < 30
                ) {
                    cols += CasColumn(
                        "Unit Balance",
                        minOf(word.x0, other.x0),
                        maxOf(word.x1, other.x1),
                        "right",
                    )
                    break
                }
            }
        } else if (word.text in ALIGN && word.text !in setOf("Unit", "Balance")) {
            cols += CasColumn(
                word.text, word.x0, word.x1, ALIGN.getValue(word.text),
            )
        }
    }
    return cols.sortedBy { it.xLo }
}

/** cams_detailed.py:101-146 detect_txn_columns. */
internal fun detectTxnColumns(
    lines: List<CasLine>,
    startIdx: Int,
): Triple<Int, Int, List<CasColumn>>? {
    for (i in startIdx until lines.size) {
        val window = mutableListOf(lines[i])
        for (j in i + 1 until lines.size) {
            if (lines[j].baseline - lines[i].baseline > HEADER_WINDOW_Y) break
            window += lines[j]
        }
        val allWords = window.flatMap(::wordsOnLine)
        val labels = allWords.map { it.text }
            .filter { it in TXN_HEADER_LABELS }.toSet()
        if (labels.size < TXN_MIN_HITS) continue
        return Triple(i, i + window.size - 1, buildColumns(allWords))
    }
    return null
}

/** cams_detailed.py:188-215 _column_ranges. */
private fun columnRanges(
    columns: List<CasColumn>,
    numericZoneWidth: Float = NUMERIC_ZONE_WIDTH,
): List<Triple<CasColumn, Float, Float>> {
    val sorted = columns.sortedBy { (it.xLo + it.xHi) / 2 }
    return sorted.mapIndexed { i, col ->
        if (col.alignment == "right") {
            Triple(col, col.xHi - numericZoneWidth, col.xHi + 3.0f)
        } else {
            val hi = if (i + 1 < sorted.size) {
                val nxt = sorted[i + 1]
                if (nxt.alignment == "right") {
                    nxt.xHi - numericZoneWidth
                } else {
                    nxt.xLo - 3.0f
                }
            } else {
                Float.POSITIVE_INFINITY
            }
            Triple(col, col.xLo - 3.0f, hi)
        }
    }
}

private fun renderCells(
    cells: Map<String, List<CasPositionedAtom>>,
): Map<String, String> {
    val out = mutableMapOf<String, String>()
    for ((label, atoms) in cells) {
        if (atoms.isEmpty()) continue
        val sorted = atoms.sortedBy { it.x0 }
        // Word pieces interpolated from one multi-word atom sit
        // one space-width apart (~4.3pt at 8pt type in the
        // summary fixture); a 0.6*height gap threshold ate those
        // spaces ("AlphaFlexiCapFundGrowth"). cams_detailed.py
        // _words_on_line min_gap is 1.5: pieces closer than that
        // are glyph fragments of one word, wider is a space.
        val gap = 1.5f
        val parts = StringBuilder()
        var prevX1: Float? = null
        for (atom in sorted) {
            if (prevX1 != null && atom.x0 - prevX1!! > gap) parts.append(' ')
            parts.append(atom.text)
            prevX1 = atom.x1
        }
        out[label] = parts.toString().trim()
    }
    return out
}

/** cams_detailed.py:218-243 assign_cells (word-piece midpoints). */
internal fun assignCells(
    line: CasLine,
    columns: List<CasColumn>,
): Map<String, String> {
    val ranges = columnRanges(columns)
    val cells = columns.associate { it.label to mutableListOf<CasPositionedAtom>() }
    for (atom in line.atoms.flatMap(::wordPieces)) {
        val xMid = (atom.x0 + atom.x1) / 2
        for ((col, lo, hi) in ranges) {
            if (xMid >= lo && xMid < hi) {
                cells.getValue(col.label) += atom
                break
            }
        }
    }
    return renderCells(cells)
}

// ---------------------------------------------------------------------------
// cams_detailed.py label regexes (verbatim)
// ---------------------------------------------------------------------------

private val FOLIO_LINE_RE = Regex(
    """Folio\s+No\s*:\s*(\d+(?:\s*/\s*\d+)?)""" +
        """(?:.*?PAN\s*:\s*([A-Z]{5}\d{4}[A-Z]))?""" +
        """(?:.*?KYC\s*:\s*(OK|NOT OK))?""" +
        """(?:.*?PAN\s*:\s*(OK|NOT OK))?""",
    RegexOption.IGNORE_CASE,
)
private val INLINE_ISIN_RE = Regex(
    """[-\s]*ISIN\s*:\s*([A-Z0-9]+)""", RegexOption.IGNORE_CASE,
)
private val INLINE_ADVISOR_RE = Regex(
    """[-\s]*\(\s*Advisor\s*:\s*([^)]+?)\s*\)""", RegexOption.IGNORE_CASE,
)
private val SCHEME_HEAD_RTA_RE = Regex(
    """Registrar\s*:\s*(\S+)""", RegexOption.IGNORE_CASE,
)
private val FULL_ISIN_RE = Regex("""^INF[0-9A-Z]{8}\d$""")
private val ISIN_ANYWHERE_RE = Regex("""\bINF[0-9A-Z]{8}\d\b""")
private val RTA_TOKEN_RE = Regex(
    """\b(CAMS|KFINTECH|KFIN|KARVY)\b""", RegexOption.IGNORE_CASE,
)
private val OPEN_BAL_RE = Regex(
    """Opening\s+Unit\s+Balance\s*:?\s*([\d,.]+)""", RegexOption.IGNORE_CASE,
)
private val CLOSE_BAL_RE = Regex(
    """Closing\s+Unit\s+Balance\s*:?\s*([\d,.]+)""", RegexOption.IGNORE_CASE,
)
private val NAV_RE = Regex(
    """NAV\s+on\s+(\d{2}-[A-Za-z]{3}-\d{4})\s*:\s*INR\s*([\d,.]+)""",
    RegexOption.IGNORE_CASE,
)
private val VALUATION_RE = Regex(
    """(?:Valuation|Market\s+Value)\s+on\s+(\d{2}-[A-Za-z]{3}-\d{4})""" +
        """\s*:\s*INR\s*([\d,.]+)""",
    RegexOption.IGNORE_CASE,
)
private val COST_VALUE_RE = Regex(
    """Total\s+Cost\s+Value\s*:?\s*([\d,.]+)""", RegexOption.IGNORE_CASE,
)
private val NOMINEE_RE = Regex(
    """Nominee\s+1\s*:\s*([^:]*?)\s*(?:Nominee\s+2\s*:\s*([^:]*?)\s*""" +
        """(?:Nominee\s+3\s*:\s*(.*?))?)?$""",
    RegexOption.IGNORE_CASE,
)
private val STMT_PERIOD_RE = Regex(
    """(\d{2}-[A-Za-z]{3}-\d{4})\s+To\s+(\d{2}-[A-Za-z]{3}-\d{4})""",
    RegexOption.IGNORE_CASE,
)
private val AMC_RE = Regex(
    """^(.+?\s+(?:MF|Mutual\s*Fund|Fund\s*House))$""",
    RegexOption.IGNORE_CASE,
)
private val DATE_CELL_RE = Regex(
    """^\s*(\d{1,2}[-\s]*[A-Za-z]{3}[-\s]*\d{4})""",
)
private const val CONTINUATION_MAX_GAP = 10.0f

/** cams_detailed.py:284-295 _continuation_text. */
private fun continuationText(cells: Map<String, String>): String? {
    val filled = cells.filterValues { it.isNotBlank() }.keys.toList()
    if (filled != listOf("Transaction")) return null
    return cells["Transaction"]?.trim()?.takeIf { it.isNotEmpty() }
}

/** cams_detailed.py:298-311 _decimal. */
internal fun casparserDecimal(s: String?): BigDecimal? {
    var value = s?.trim() ?: return null
    if (value.isEmpty()) return null
    val neg = value.startsWith("(") || value.startsWith("-")
    value = value.trimStart('(').trimEnd(')').trimStart('-')
        .replace(",", "")
    val parsed = value.toBigDecimalOrNull() ?: return null
    return if (neg) parsed.negate() else parsed
}

// ---------------------------------------------------------------------------
// casparser types.py shapes (folio/scheme/transaction), internal
// ---------------------------------------------------------------------------

internal class CasTxn(
    val date: LocalDate,
    var description: String,
    var amount: BigDecimal?,
    var units: BigDecimal?,
    var nav: BigDecimal?,
    val navDerived: Boolean,
    val balance: BigDecimal?,
    var type: String,
    var dividendRate: BigDecimal?,
    var giftFolio: String?,
)

internal class CasScheme(
    var name: String,
    val advisor: String?,
    val rta: String,
    val rtaCode: String,
    val isin: String?,
    var open: BigDecimal = BigDecimal.ZERO,
    var close: BigDecimal = BigDecimal.ZERO,
    var closeCalculated: BigDecimal = BigDecimal.ZERO,
    var valuationDate: LocalDate? = null,
    var valuationNav: BigDecimal = BigDecimal.ZERO,
    var valuationValue: BigDecimal = BigDecimal.ZERO,
    var valuationCost: BigDecimal? = null,
    val transactions: MutableList<CasTxn> = mutableListOf(),
    var nominees: List<String> = emptyList(),
)

internal class CasFolio(
    val folio: String,
    val amc: String,
    val panRaw: String?,
    val schemes: MutableList<CasScheme> = mutableListOf(),
) {
    var holderNameSeen: Boolean = false
}

internal class CasDataPort(
    val periodFrom: LocalDate?,
    val periodTo: LocalDate?,
    val folios: List<CasFolio>,
    val isSummary: Boolean,
    val warnings: List<String>,
    val skippedRows: Int,
)

/** cams_detailed.py:319-380 _apply_balance_sign_fix. */
private fun applyBalanceSignFix(scheme: CasScheme) {
    val tol = BigDecimal("0.005")
    var prevBalance: BigDecimal = scheme.open
    for (t in scheme.transactions) {
        val units = t.units ?: continue
        val balance = t.balance ?: continue
        if ((prevBalance + units - balance).abs() <= tol) {
            prevBalance = balance
            continue
        }
        if ((prevBalance - units - balance).abs() <= tol) {
            val flipped = units.negate()
            t.units = flipped
            t.amount = t.amount?.negate()
            val (newType, newDiv) =
                casparserTransactionType(t.description, flipped)
            t.type = newType
            t.dividendRate = newDiv
            t.giftFolio = if (newType in setOf("GIFT_IN", "GIFT_OUT")) {
                casparserGiftFolio(t.description)
            } else {
                null
            }
        }
        prevBalance = balance
    }
    var total = scheme.open
    for (t in scheme.transactions) {
        t.units?.let { total += it }
    }
    scheme.closeCalculated = total
}

/** cams_detailed.py:383-434 _reconcile_balances. */
private fun reconcileBalances(scheme: CasScheme): List<String> {
    val tol = BigDecimal("0.005")
    val warnings = mutableListOf<String>()
    val label = "'${scheme.name}' [${scheme.rtaCode}]"
    var running: BigDecimal = scheme.open
    for (t in scheme.transactions) {
        t.units?.let { running += it }
        val printed = t.balance ?: continue
        if ((running - printed).abs() > tol) {
            warnings += "$label: unit-balance discontinuity at ${t.date} " +
                "(${t.type}) — computed $running but statement printed " +
                "$printed (Δ=${running - printed}); a transaction row " +
                "may be missing or mis-parsed"
            running = printed
        }
    }
    if ((running - scheme.close).abs() > tol) {
        warnings += "$label: closing unit balance mismatch — computed " +
            "$running but statement printed ${scheme.close} " +
            "(Δ=${running - scheme.close}); a transaction row may be " +
            "missing or mis-parsed"
    }
    return warnings
}

// cams_detailed.py:448-488 header markers / name cleanup regexes
private val HEADER_MARKER_RE = Regex(
    """Registrar\s*:|Advisor\s*:|ISIN\s*:|Nominee\s+\d|\bARN-?\d+\b|\bINA\d+\b""",
    RegexOption.IGNORE_CASE,
)
private val SCHEME_CODE_RE = Regex(
    """^\s*(?=[A-Z0-9 ]{0,40}[A-Z])[A-Z0-9]+(?: [A-Z0-9]+)*-""",
    RegexOption.IGNORE_CASE,
)
private val TRAILING_MARKER_RE = Regex(
    """(Registrar\s*:|Advisor\s*:|ISIN\s*:|\(\s*Advisor\s*:)\s*$""",
    RegexOption.IGNORE_CASE,
)
private val NAME_EXCISE_ISIN_RE = Regex(
    """[-\s]*ISIN\s*:\s*INF[A-Z0-9]*""", RegexOption.IGNORE_CASE,
)
private val NAME_TERMINATOR_RE = Regex(
    """\(\s*Advisor\s*:|Registrar\s*:?|Nominee\s+\d|\bARN-?\d+\b|""" +
        """\bINA\d+\b|\b(?:CAMS|KFINTECH|KFIN|KARVY)\b""",
    RegexOption.IGNORE_CASE,
)
private val ADVISOR_CODE_RE = Regex(
    """\b(ARN-?\d+|INA\d+)\b""", RegexOption.IGNORE_CASE,
)
private val HOLDER_NAME_CHARS_RE = Regex("""^[A-Z][A-Za-z .'&-]*$""")

private fun isHeaderLine(text: String): Boolean =
    HEADER_MARKER_RE.containsMatchIn(text) ||
        RTA_TOKEN_RE.containsMatchIn(text) ||
        SCHEME_CODE_RE.containsMatchIn(text)

/** cams_detailed.py:501-517 _looks_like_holder_name. */
private fun looksLikeHolderName(text: String): Boolean {
    val t = text.replace(Regex("""\s+"""), " ").trim()
    val words = t.split(" ").filter { it.isNotEmpty() }
    if (words.size !in 2..8 || t.length > 80) return false
    if (!HOLDER_NAME_CHARS_RE.matches(t)) return false
    if (!words.all { it == "&" || it.first().isUpperCase() }) return false
    if (words.count { it in TXN_HEADER_LABELS } >= TXN_MIN_HITS) return false
    return !isHeaderLine(t)
}

/** cams_detailed.py:520-526 _expects_continuation. */
private fun expectsContinuation(text: String): Boolean {
    if (TRAILING_MARKER_RE.containsMatchIn(text.trim())) return true
    val adv = Regex("""\(\s*Advisor\s*:""", RegexOption.IGNORE_CASE)
        .find(text) ?: return false
    return ")" !in text.substring(adv.range.last + 1)
}

/** cams_detailed.py:529-543 _find_scheme_line. */
private fun findSchemeLine(lines: List<String>): Int? {
    for ((k, ln) in lines.withIndex()) {
        if (!SCHEME_CODE_RE.containsMatchIn(ln)) continue
        if (ln.substringBefore("-").trim().uppercase() == "ARN") continue
        return k
    }
    return null
}

/** cams_detailed.py:546-562 _header_member_indices. */
private fun headerMemberIndices(lines: List<String>): List<Int> {
    val out = mutableListOf<Int>()
    var forced = false
    for ((idx, ln) in lines.withIndex()) {
        if (forced || isHeaderLine(ln)) {
            out += idx
            forced = expectsContinuation(ln)
        } else {
            forced = false
        }
    }
    return out
}

private data class RegionCandidate(
    val lines: List<String>,
    val schemeLineIndex: Int,
    val members: List<Int>,
    val headerText: String,
)

/** cams_detailed.py:565-583 _region_candidate. */
private fun regionCandidate(buf: List<String>): RegionCandidate? {
    val lines = buf.map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null
    val sIdx = findSchemeLine(lines) ?: return null
    val members = headerMemberIndices(lines)
    val headerText = members.joinToString(" ") { lines[it] }
    if ("Registrar" !in headerText) return null
    return RegionCandidate(lines, sIdx, members, headerText)
}

/**
 * cams_detailed.py:586-673 _build_scheme_from_buffer. isin_search
 * enrichment absent (file header): inline ISIN only.
 */
private fun buildSchemeFromBuffer(
    buf: List<String>,
    periodTo: LocalDate?,
): CasScheme? {
    val cand = regionCandidate(buf) ?: return null
    val (lines, sIdx, members, headerText) = cand
    val code = lines[sIdx].substringBefore("-").trim()
    val schemeRest = lines[sIdx].substringAfter("-", "")
    var nameText = (listOf(schemeRest) +
        members.filter { it > sIdx }.map { lines[it] }).joinToString(" ")
    nameText = INLINE_ADVISOR_RE.replace(nameText, "")
    nameText = NAME_EXCISE_ISIN_RE.replace(nameText, "")
    val cut = NAME_TERMINATOR_RE.find(nameText)
    val rawName = if (cut != null) nameText.substring(0, cut.range.first)
    else nameText
    val name = casparserParsedSchemeName(rawName)

    var inlineIsin = INLINE_ISIN_RE.find(headerText)
        ?.groupValues?.get(1)?.trim()
    if (inlineIsin.isNullOrEmpty() || !FULL_ISIN_RE.matches(inlineIsin)) {
        inlineIsin = ISIN_ANYWHERE_RE.find(headerText)?.value
    }
    var advisor = INLINE_ADVISOR_RE.find(headerText)
        ?.groupValues?.get(1)?.trim()
    if (advisor != null) {
        ADVISOR_CODE_RE.find(advisor)?.let { advisor = it.groupValues[1] }
    }
    val rta = RTA_TOKEN_RE.find(headerText)?.groupValues?.get(1)?.uppercase()
        ?: SCHEME_HEAD_RTA_RE.find(headerText)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
        ?: "CAMS"
    var nominees: List<String> = emptyList()
    for (ln in lines) {
        val nm = NOMINEE_RE.find(ln) ?: continue
        nominees = listOf(
            nm.groupValues.getOrNull(1)?.trim().orEmpty(),
            nm.groupValues.getOrNull(2)?.trim().orEmpty(),
            nm.groupValues.getOrNull(3)?.trim().orEmpty(),
        ).filter { it.isNotEmpty() }
        break
    }
    return CasScheme(
        name = name,
        advisor = advisor,
        rta = rta,
        rtaCode = code,
        isin = inlineIsin,
        valuationDate = periodTo,
        nominees = nominees,
    )
}

/** cams_detailed.py:676-688 _abandoned_region_warning. */
private fun abandonedRegionWarning(buf: List<String>, where: String): String? {
    val cand = regionCandidate(buf) ?: return null
    return "scheme header region discarded at $where without an " +
        "'Opening Unit Balance' anchor; its scheme and transactions " +
        "were skipped"
}

// ---------------------------------------------------------------------------
// cams_detailed.py:695-1033 parse
// ---------------------------------------------------------------------------

internal fun parseCamsDetailed(pages: List<CasPage>): CasDataPort {
    var periodFrom: LocalDate? = null
    var periodTo: LocalDate? = null
    // Keyed by (amc, folio_no): cams_detailed.py:758-761.
    val folios = linkedMapOf<Pair<String, String>, CasFolio>()
    var currentAmc: String? = null
    var currentFolio: CasFolio? = null
    var currentScheme: CasScheme? = null
    var lastColumns: List<CasColumn> = emptyList()
    var headerBuf = mutableListOf<String>()
    var headerActive = false
    var holderNameLinesLeft = 0
    val parseWarnings = mutableListOf<String>()
    var skipped = 0

    for (page in pages) {
        val headerPos = detectTxnColumns(page.lines, 0)
        val colFirst: Int
        val headerIdx: Int
        val columns: List<CasColumn>
        if (headerPos != null) {
            colFirst = headerPos.first
            headerIdx = headerPos.second
            columns = headerPos.third
            lastColumns = columns
        } else {
            colFirst = -1
            headerIdx = -1
            columns = lastColumns
        }
        var contLineIdx = -2
        var contBaseline = 0f

        for ((i, line) in page.lines.withIndex()) {
            val text = line.text
            if (periodFrom == null) {
                STMT_PERIOD_RE.find(text)?.let { m ->
                    periodFrom = parseCasDate(m.groupValues[1], null)
                    periodTo = parseCasDate(m.groupValues[2], null)
                }
            }
            val amcMatch = AMC_RE.matchEntire(text.trim())
            if (amcMatch != null) {
                currentAmc = amcMatch.groupValues[0]
                if (headerActive) {
                    abandonedRegionWarning(headerBuf, "AMC boundary")?.let {
                        parseWarnings += it
                        skipped++
                    }
                }
                headerBuf = mutableListOf()
                headerActive = false
                holderNameLinesLeft = 0
                continue
            }

            val folioMatch = if ("Folio No" in text &&
                !DATE_CELL_RE.containsMatchIn(text)
            ) {
                FOLIO_LINE_RE.find(text)
            } else {
                null
            }
            if (folioMatch != null) {
                val folioNo = folioMatch.groupValues[1].trim()
                val folioKey = canonicalAmcKey(currentAmc) to folioNo
                val folio = folios.getOrPut(folioKey) {
                    CasFolio(
                        folio = folioNo,
                        amc = currentAmc ?: "UNKNOWN",
                        panRaw = folioMatch.groupValues.getOrNull(2)
                            ?.takeIf { it.isNotEmpty() },
                    )
                }
                currentFolio = folio
                currentScheme = null
                holderNameLinesLeft = if (!folio.holderNameSeen) 2 else 0
                if (headerActive) {
                    abandonedRegionWarning(headerBuf, "folio boundary")?.let {
                        parseWarnings += it
                        skipped++
                    }
                }
                headerBuf = mutableListOf()
                headerActive = true
                continue
            }

            if (holderNameLinesLeft > 0 && currentFolio != null) {
                holderNameLinesLeft--
                val stripped = text.trim()
                if (looksLikeHolderName(stripped)) {
                    // Observed, never stored (file header).
                    currentFolio!!.holderNameSeen = true
                    holderNameLinesLeft = 0
                } else if (isHeaderLine(stripped) ||
                    OPEN_BAL_RE.containsMatchIn(stripped)
                ) {
                    holderNameLinesLeft = 0
                }
            }

            val openMatch = OPEN_BAL_RE.find(text)
            if (openMatch != null) {
                if (headerActive) {
                    currentScheme = buildSchemeFromBuffer(headerBuf, periodTo)
                    val built = currentScheme
                    if (built != null) {
                        currentFolio?.schemes?.add(built)
                    } else {
                        parseWarnings += "unparseable scheme header region " +
                            "before 'Opening Unit Balance' on page " +
                            "${page.number}; the scheme and its " +
                            "transactions were skipped"
                        skipped++
                    }
                    headerActive = false
                    headerBuf = mutableListOf()
                }
                currentScheme?.let { scheme ->
                    scheme.open = casparserDecimal(openMatch.groupValues[1])
                        ?: BigDecimal.ZERO
                    scheme.closeCalculated = scheme.open
                }
                continue
            }

            var consumedFooter = false
            currentScheme?.let { scheme ->
                CLOSE_BAL_RE.find(text)?.let { m ->
                    scheme.close = casparserDecimal(m.groupValues[1])
                        ?: BigDecimal.ZERO
                    headerBuf = mutableListOf()
                    headerActive = true
                    consumedFooter = true
                }
                NAV_RE.find(text)?.let { m ->
                    scheme.valuationDate =
                        parseCasDate(m.groupValues[1], null)
                    scheme.valuationNav =
                        casparserDecimal(m.groupValues[2]) ?: BigDecimal.ZERO
                    consumedFooter = true
                }
                VALUATION_RE.find(text)?.let { m ->
                    scheme.valuationDate =
                        parseCasDate(m.groupValues[1], null)
                    scheme.valuationValue =
                        casparserDecimal(m.groupValues[2]) ?: BigDecimal.ZERO
                    consumedFooter = true
                }
                COST_VALUE_RE.find(text)?.let { m ->
                    scheme.valuationCost =
                        casparserDecimal(m.groupValues[1])
                    consumedFooter = true
                }
                if (!headerActive) {
                    NOMINEE_RE.find(text)?.let { m ->
                        val noms = listOf(
                            m.groupValues.getOrNull(1)?.trim().orEmpty(),
                            m.groupValues.getOrNull(2)?.trim().orEmpty(),
                            m.groupValues.getOrNull(3)?.trim().orEmpty(),
                        ).filter { it.isNotEmpty() }
                        if (noms.isNotEmpty()) scheme.nominees = noms
                    }
                }
            }

            if (headerActive) {
                if (!consumedFooter && i !in colFirst..headerIdx) {
                    headerBuf += text
                }
                continue
            }
            val scheme = currentScheme ?: continue

            if (columns.isNotEmpty() && i > headerIdx) {
                val cells = assignCells(line, columns)
                val dateStr = cells["Date"]?.trim().orEmpty()
                val desc = cells["Transaction"]?.trim().orEmpty()
                val dateMatch = DATE_CELL_RE.find(dateStr)
                if (dateMatch == null) {
                    if (i == contLineIdx + 1 &&
                        line.baseline - contBaseline <= CONTINUATION_MAX_GAP &&
                        scheme.transactions.isNotEmpty()
                    ) {
                        continuationText(cells)?.let { tail ->
                            val txn = scheme.transactions.last()
                            txn.description = "${txn.description} $tail"
                            val (newType, divRate) = casparserTransactionType(
                                txn.description, txn.units,
                            )
                            txn.type = newType
                            txn.dividendRate = divRate
                            if (newType in setOf("GIFT_IN", "GIFT_OUT")) {
                                txn.giftFolio =
                                    casparserGiftFolio(txn.description)
                            }
                            contLineIdx = i
                            contBaseline = line.baseline
                        }
                    }
                    continue
                }
                if (desc.isEmpty()) continue
                val cleanDate = dateMatch.groupValues[1]
                    .replace(Regex("""[-\s]+"""), "-").trim('-')
                val date = parseCasDate(cleanDate, periodTo) ?: continue
                val amt = casparserDecimal(cells["Amount"])
                val units = casparserDecimal(cells["Units"])
                var nav = casparserDecimal(
                    cells["Price"]?.takeIf { it.isNotBlank() }
                        ?: cells["NAV"],
                )
                val bal = casparserDecimal(cells["Unit Balance"])
                if (amt == null && units == null && bal == null &&
                    !desc.startsWith("***")
                ) {
                    continue
                }
                var navDerived = false
                if (nav == null && amt != null && units != null &&
                    units.signum() != 0
                ) {
                    nav = amt.divide(units, 4, RoundingMode.HALF_EVEN)
                    navDerived = true
                }
                val (txnType, dividendRate) =
                    casparserTransactionType(desc, units)
                val giftFolio = if (txnType in setOf("GIFT_IN", "GIFT_OUT")) {
                    casparserGiftFolio(desc)
                } else {
                    null
                }
                if (units != null) scheme.closeCalculated += units
                scheme.transactions += CasTxn(
                    date = date,
                    description = desc,
                    amount = amt,
                    units = units,
                    nav = nav,
                    navDerived = navDerived,
                    balance = bal,
                    type = txnType,
                    dividendRate = dividendRate,
                    giftFolio = giftFolio,
                )
                contLineIdx = i
                contBaseline = line.baseline
            }
        }
    }

    if (headerActive) {
        abandonedRegionWarning(headerBuf, "end of document")?.let {
            parseWarnings += it
            skipped++
        }
    }
    for (folio in folios.values) {
        for (scheme in folio.schemes) {
            applyBalanceSignFix(scheme)
            parseWarnings += reconcileBalances(scheme)
        }
    }
    return CasDataPort(
        periodFrom = periodFrom,
        periodTo = periodTo,
        folios = folios.values.toList(),
        isSummary = false,
        warnings = parseWarnings,
        skippedRows = skipped,
    )
}

// ---------------------------------------------------------------------------
// cams_summary.py
// ---------------------------------------------------------------------------

private val SUMMARY_HEADER_LABELS = setOf(
    "Folio", "No", "No.", "ISIN", "Scheme", "Name", "Cost", "Value",
    "Unit", "Balance", "Closing", "NAV", "Date", "Price", "Market",
    "Registrar",
)
private const val SUMMARY_MIN_HITS = 5

// cams_summary.py:67-79 COLUMN_RULES
private data class SummaryColumnRule(
    val required: Set<String>,
    val label: String,
    val alignment: String,
)

private val COLUMN_RULES = listOf(
    SummaryColumnRule(setOf("Folio"), "Folio", "left"),
    SummaryColumnRule(setOf("ISIN"), "ISIN", "left"),
    SummaryColumnRule(setOf("Scheme"), "Scheme", "left"),
    SummaryColumnRule(setOf("Cost"), "Cost", "right"),
    SummaryColumnRule(setOf("Closing", "Balance"), "Balance", "right"),
    SummaryColumnRule(setOf("Unit", "Balance"), "Balance", "right"),
    SummaryColumnRule(setOf("NAV", "Date"), "NAVDate", "left"),
    SummaryColumnRule(setOf("NAV"), "NAV", "right"),
    SummaryColumnRule(setOf("Price"), "NAV", "right"),
    SummaryColumnRule(setOf("Market"), "MarketValue", "right"),
    SummaryColumnRule(setOf("Registrar"), "Registrar", "left"),
)
private const val XCLUSTER_GAP = 7.0f
private const val SUMMARY_NUMERIC_WIDTH = 42.0f

/** cams_summary.py:83-103 _words_on_line (whitespace splits too). */
private fun summaryWordsOnLine(line: CasLine): List<CasPositionedAtom> =
    line.atoms.flatMap(::wordPieces).sortedBy { it.x0 }

/** cams_summary.py:106-127 detect_summary_columns. */
internal fun detectSummaryColumns(
    lines: List<CasLine>,
    startIdx: Int,
): Pair<Int, List<CasColumn>>? {
    for (i in startIdx until lines.size) {
        val window = mutableListOf(lines[i])
        for (j in i + 1 until lines.size) {
            if (lines[j].baseline - lines[i].baseline > HEADER_WINDOW_Y) break
            window += lines[j]
        }
        val words = window.flatMap(::summaryWordsOnLine)
        val labels = words.map { it.text }
            .filter { it in SUMMARY_HEADER_LABELS }.toSet()
        if (labels.size >= SUMMARY_MIN_HITS &&
            "Folio" in labels && "Scheme" in labels
        ) {
            return (i + window.size - 1) to buildSummaryColumns(words)
        }
    }
    return null
}

/** cams_summary.py:130-162 _build_summary_columns. */
private fun buildSummaryColumns(
    words: List<CasPositionedAtom>,
): List<CasColumn> {
    val sorted = words.sortedBy { it.x0 }
    val clusters = mutableListOf<MutableList<CasPositionedAtom>>()
    var cur = mutableListOf<CasPositionedAtom>()
    var curMaxX1 = 0f
    for (w in sorted) {
        if (cur.isNotEmpty() && w.x0 - curMaxX1 > XCLUSTER_GAP) {
            clusters += cur
            cur = mutableListOf()
            curMaxX1 = 0f
        }
        cur += w
        curMaxX1 = maxOf(curMaxX1, w.x1)
    }
    if (cur.isNotEmpty()) clusters += cur
    val cols = mutableListOf<CasColumn>()
    val seen = mutableSetOf<String>()
    for (cluster in clusters) {
        val tokens = cluster.map { it.text }.toSet()
        for (rule in COLUMN_RULES) {
            if (rule.required.all { it in tokens } && rule.label !in seen) {
                cols += CasColumn(
                    rule.label,
                    cluster.minOf { it.x0 },
                    cluster.maxOf { it.x1 },
                    rule.alignment,
                )
                seen += rule.label
                break
            }
        }
    }
    return cols.sortedBy { it.xLo }
}

/**
 * cams_summary.py:343-380 assign_summary_cells, word-box form: a
 * numeric word ending in a right-aligned column goes there whole
 * (run[-1] rule); pitch rejection classified in the file header.
 */
internal fun assignSummaryCells(
    line: CasLine,
    columns: List<CasColumn>,
): Map<String, String> {
    val ranges = columnRanges(columns, SUMMARY_NUMERIC_WIDTH)
    fun columnAt(x: Float): CasColumn? =
        ranges.firstOrNull { (_, lo, hi) -> x >= lo && x < hi }?.first
    val cells = columns.associate {
        it.label to mutableListOf<CasPositionedAtom>()
    }
    val numericWord = Regex("""^[(\-]?\d[\d,]*(\.\d+)?\)?-?$""")
    for (atom in line.atoms.flatMap(::wordPieces)) {
        val endCol = columnAt(atom.x1 - 0.01f)
        val col = if (endCol != null && endCol.alignment == "right" &&
            numericWord.matches(atom.text)
        ) {
            endCol
        } else {
            columnAt((atom.x0 + atom.x1) / 2)
        }
        if (col != null) cells.getValue(col.label) += atom
    }
    return renderCells(cells)
}

private val FOLIO_CELL_RE = Regex("""^\s*(\d{6,}(?:\s*/\s*\d+)?)""")
private val ISIN_CELL_RE = Regex("""(INF[A-Z0-9]{8}\d)""")
private val SUMMARY_DATE_RE = Regex(
    """as\s+on\s+(\d{2}-[A-Za-z]{3}-\d{4})""", RegexOption.IGNORE_CASE,
)
private val SCHEME_CELL_RE = Regex("""^\s*([\w\s]{2,15}?)\s*-\s*(.+)$""")
private val SCHEME_LOOKS_LIKE_DATA = Regex(
    """^\s*[A-Z0-9][\w\s]{1,15}\s*-\s*\S""",
)
private val SUMMARY_TOTAL_RE = Regex(
    """^\s*(?:grand\s+|sub\s+|portfolio\s+)?total\b""",
    RegexOption.IGNORE_CASE,
)

/** cams_summary.py:411-579 parse (folio keyed by (amc, folio)). */
internal fun parseCamsSummary(pages: List<CasPage>): CasDataPort {
    var statementDate: LocalDate? = null
    val folios = linkedMapOf<Pair<String, String>, CasFolio>()
    var currentAmc: String? = null
    var currentScheme: CasScheme? = null
    var lastColumns: List<CasColumn> = emptyList()

    for (page in pages) {
        val headerPos = detectSummaryColumns(page.lines, 0)
        val headerIdx: Int
        val columns: List<CasColumn>
        if (headerPos != null) {
            headerIdx = headerPos.first
            columns = headerPos.second
            lastColumns = columns
        } else {
            headerIdx = -1
            columns = lastColumns
        }
        for ((i, line) in page.lines.withIndex()) {
            val text = line.text
            if (statementDate == null) {
                SUMMARY_DATE_RE.find(text)?.let { m ->
                    statementDate = parseCasDate(m.groupValues[1], null)
                }
            }
            val amcMatch = AMC_RE.matchEntire(text.trim())
            if (amcMatch != null) {
                currentAmc = amcMatch.groupValues[0]
                continue
            }
            if (columns.isEmpty() || i <= headerIdx) continue

            val cells = assignSummaryCells(line, columns)
            var folioCell = cells["Folio"]?.trim().orEmpty()
            val isinRaw = cells["ISIN"]?.trim().orEmpty()
            val isinCell = (ISIN_CELL_RE.find(isinRaw)
                ?: ISIN_CELL_RE.find(folioCell))?.groupValues?.get(1).orEmpty()
            folioCell = FOLIO_CELL_RE.find(folioCell)
                ?.groupValues?.get(1)?.trim().orEmpty()
            val schemeCell = cells["Scheme"]?.trim().orEmpty()
            val balanceCell = cells["Balance"]?.trim().orEmpty()
            val navDateCell = cells["NAVDate"]?.trim().orEmpty()
            val navCell = cells["NAV"]?.trim().orEmpty()
            val valueCell = cells["MarketValue"]?.trim().orEmpty()
            val costCell = cells["Cost"]?.trim().orEmpty()
            val rtaCell = cells["Registrar"]?.trim().orEmpty()

            if (folioCell.isEmpty() &&
                (SUMMARY_TOTAL_RE.containsMatchIn(schemeCell) ||
                    SUMMARY_TOTAL_RE.containsMatchIn(text.trim()))
            ) {
                currentScheme = null
                continue
            }
            val isMain = folioCell.isNotEmpty() && schemeCell.isNotEmpty() &&
                SCHEME_LOOKS_LIKE_DATA.containsMatchIn(schemeCell)
            val isContinuation = currentScheme != null &&
                folioCell.isEmpty() && schemeCell.isNotEmpty() &&
                navDateCell.isEmpty() && balanceCell.isEmpty() &&
                navCell.isEmpty() && valueCell.isEmpty() && costCell.isEmpty()

            if (isMain) {
                val folioNo = folioCell.trim()
                val folio = folios.getOrPut(
                    canonicalAmcKey(currentAmc) to folioNo,
                ) {
                    CasFolio(folioNo, currentAmc ?: "UNKNOWN", panRaw = null)
                }
                var code = ""
                var name = schemeCell
                SCHEME_CELL_RE.find(schemeCell)?.let { m ->
                    code = m.groupValues[1].trim()
                    name = m.groupValues[2].trim()
                }
                val balance = casparserDecimal(balanceCell) ?: BigDecimal.ZERO
                val nav = casparserDecimal(navCell) ?: BigDecimal.ZERO
                val cost = if (costCell.isNotEmpty()) {
                    casparserDecimal(costCell)
                } else {
                    null
                }
                val marketValue =
                    casparserDecimal(valueCell) ?: BigDecimal.ZERO
                val navDate = when {
                    navDateCell.isNotEmpty() -> parseCasDate(
                        navDateCell.replace(Regex("""[-\s]+"""), "-"),
                        null,
                    )
                    else -> statementDate
                } ?: LocalDate.of(1970, 1, 1)
                val scheme = CasScheme(
                    name = name,
                    advisor = null,
                    rta = rtaCell.ifEmpty { "CAMS" },
                    rtaCode = code,
                    isin = isinCell.takeIf { it.isNotEmpty() },
                    open = balance,
                    close = balance,
                    closeCalculated = balance,
                    valuationDate = navDate,
                    valuationNav = nav,
                    valuationValue = marketValue,
                    valuationCost = cost,
                )
                folio.schemes += scheme
                currentScheme = scheme
                continue
            }
            if (isContinuation) {
                currentScheme!!.name =
                    (currentScheme!!.name + " " + schemeCell).trim()
            }
        }
    }
    return CasDataPort(
        periodFrom = statementDate,
        periodTo = statementDate,
        folios = folios.values.toList(),
        isSummary = true,
        warnings = emptyList(),
        skippedRows = 0,
    )
}

// ---------------------------------------------------------------------------
// detect.py + conversion to ParseResult (cas_pdf.py:_parse_mf_cas)
// ---------------------------------------------------------------------------

/** detect.py:61-77 detect_file_type (watermarks), text form. */
internal fun detectCasFileType(text: String): SourceKind? = when {
    "CAMSCASWS" in text -> SourceKind.CAMS_CAS
    "KFINCASWS" in text -> SourceKind.KFINTECH_CAS
    else -> null
}

/** detect.py:80-98 detect_cas_type: true = SUMMARY, false = DETAILED. */
internal fun detectCasIsSummary(text: String): Boolean? {
    val m = Regex(
        """consolidated\s+account\s+(statement|summary)""",
        RegexOption.IGNORE_CASE,
    ).find(text) ?: return null
    return m.groupValues[1].lowercase() == "summary"
}

/** cas_pdf.py:148-187 _merge_scheme_rows, within one folio. */
private fun mergeSchemeRows(schemes: List<CasScheme>): List<CasScheme> {
    val merged = mutableListOf<CasScheme>()
    val pos = mutableMapOf<String, Int>()
    for (scheme in schemes) {
        val isin = scheme.isin?.trim()?.uppercase().orEmpty()
        if (isin.isEmpty()) {
            merged += scheme
            continue
        }
        val at = pos[isin]
        if (at == null) {
            pos[isin] = merged.size
            merged += scheme
            continue
        }
        val prev = merged[at]
        prev.open = prev.open.abs() + scheme.open.abs()
        prev.close = prev.close.abs() + scheme.close.abs()
        prev.closeCalculated =
            prev.closeCalculated.abs() + scheme.closeCalculated.abs()
        val costPrev = prev.valuationCost?.abs()
            ?.takeIf { it.signum() > 0 }
        val costNew = scheme.valuationCost?.abs()
            ?.takeIf { it.signum() > 0 }
        prev.valuationCost = if (costPrev != null && costNew != null) {
            costPrev + costNew
        } else {
            null
        }
        prev.valuationValue =
            prev.valuationValue.abs() + scheme.valuationValue.abs()
        prev.transactions += scheme.transactions
    }
    return merged
}

/** cas_pdf.py:56-73 TXN_MAP to Homefolio TxType (file header). */
private fun txTypeForRaw(raw: String): TxType? = when (raw) {
    "PURCHASE", "PURCHASE_SIP" -> TxType.PURCHASE
    "DIVIDEND_REINVEST" -> TxType.DIVIDEND_REINVEST
    "REDEMPTION" -> TxType.REDEMPTION
    "DIVIDEND_PAYOUT" -> TxType.DIVIDEND
    "SWITCH_IN", "SWITCH_IN_MERGER" -> TxType.SWITCH_IN
    "SWITCH_OUT" -> TxType.SWITCH_OUT
    "SWITCH_OUT_MERGER", "GIFT_OUT", "TRANSMISSION_OUT" ->
        TxType.TRANSFER_OUT
    "GIFT_IN", "TRANSMISSION_IN" -> TxType.TRANSFER_IN
    "BONUS", "SEGREGATION" -> TxType.CORPORATE_ACTION
    "STAMP_DUTY_TAX", "STT_TAX" -> TxType.CHARGE
    // MISC: auto-excluded in MfCasStaged.emit (header).
    // TDS_TAX / UNKNOWN: type=null review copies (header).
    else -> null // REVERSAL provisional below
}

private val BUY_LIKE_RAW = setOf(
    "PURCHASE", "PURCHASE_SIP", "BONUS", "DIVIDEND_REINVEST",
    "SWITCH_IN", "SWITCH_IN_MERGER",
)

/**
 * Convert casparser-shaped data to [ParseResult], feeding the
 * existing MfCasStaged emit per merged scheme (cas_pdf.py:993-1155).
 * Returns null when no folio/scheme was read, so the caller falls
 * back to the heuristic parser.
 */
internal fun casDataToParseResult(
    data: CasDataPort,
    source: SourceKind,
    fallbackPanRaw: String?,
): ParseResult? {
    if (data.folios.all { it.schemes.isEmpty() }) return null
    val warnings = data.warnings.toMutableList()
    var skipped = data.skippedRows
    if (data.isSummary) {
        warnings += "This is a SUMMARY CAS (closing balances only, no " +
            "transaction history). A closing balance adds only the " +
            "units not already explained by your other records and " +
            "updates Reconcile; upload a DETAILED CAS for accurate " +
            "FIFO lots and capital gains."
    }
    val transactions = mutableListOf<ParsedTransaction>()
    val holdings = mutableListOf<ParsedHolding>()
    val cancelledLegs = mutableListOf<MfCasStaged.CancelledLeg>()
    var firstPanMasked: String? = null

    for (folio in data.folios) {
        if (folio.folio.isBlank()) continue
        val amc = normalizeAmcName(folio.amc)
        val panRaw = folio.panRaw ?: fallbackPanRaw
        val panMasked = maskPan(panRaw)
        if (firstPanMasked == null) firstPanMasked = panMasked
        val folioMasked = maskAccountRef(
            normalizeFolioPreservingZeros(folio.folio),
        )
        val folioHash = mfFolioIdentityHash(amc, folio.folio)
        val panHash = holderIdentityHash(panRaw)

        for (scheme in mergeSchemeRows(folio.schemes)) {
            val schemeName = scheme.name.replace(Regex("""\s+"""), " ").trim()
                .takeIf { it.isNotEmpty() }
            val isin = scheme.isin?.trim()?.uppercase()
                ?.takeIf { it.isNotEmpty() }
            if (isin == null && schemeName == null) {
                warnings += "Skipped unnamed scheme without ISIN in " +
                    "folio ${folioMasked ?: "unknown"}."
                skipped++
                continue
            }
            val buffer = mutableListOf<ParsedTransaction>()
            for (txn in scheme.transactions) {
                val raw = txn.type
                val signedUnits = txn.units
                val signedAmount = txn.amount
                // cas_pdf.py:1018-1023 reversal staging.
                val reversal = raw == "REVERSAL" ||
                    (raw in BUY_LIKE_RAW &&
                        (signedUnits?.signum() ?: 0) < 0)
                val type = if (reversal) {
                    when {
                        (signedUnits?.signum() ?: 0) < 0 ->
                            TxType.TRANSFER_OUT
                        (signedUnits?.signum() ?: 0) > 0 ->
                            TxType.TRANSFER_IN
                        else -> null
                    }
                } else {
                    txTypeForRaw(raw)
                }
                val unitsMagnitude = signedUnits?.abs()
                // cas_pdf.py:1179 units = abs(_dec(units)): a
                // dividend payout printed without units moved zero
                // units (known 0, oracle quantity 0), while its
                // unprinted NAV stays null here (oracle price 0 is
                // a collapsed unknown; flagged divergence). Charge
                // rows keep null quantity (oracle drops them).
                val quantity = if (raw == "DIVIDEND_PAYOUT") {
                    unitsMagnitude ?: BigDecimal.ZERO
                } else {
                    unitsMagnitude?.takeUnless {
                        it.signum() == 0 && raw in setOf(
                            "STAMP_DUTY_TAX", "STT_TAX", "TDS_TAX",
                            "MISC", "UNKNOWN",
                        )
                    }
                }
                val rowWarnings = mutableListOf<String>()
                val isinBadCheckDigit = isin != null &&
                    !isinCheckDigitValid(isin)
                if (isinBadCheckDigit) {
                    rowWarnings += "ISIN $isin fails its check digit; " +
                        "it may have been misread from the PDF - " +
                        "verify in review"
                }
                if (raw == "SWITCH_IN_MERGER") {
                    rowWarnings += "Scheme merger allotment " +
                        "(SWITCH_IN_MERGER) on ${txn.date}: verify " +
                        "original acquisition date/cost if merging " +
                        "from a pre-existing scheme."
                }
                if (raw in setOf("GIFT_IN", "TRANSMISSION_IN")) {
                    rowWarnings += "$raw on ${txn.date}: the cost and " +
                        "purchase date belong to the previous owner; " +
                        "enter them until then they are unknown."
                }
                if (txn.navDerived) {
                    rowWarnings += "NAV derived from amount/units " +
                        "(no Price column printed); verify in review"
                }
                buffer += finishRow(
                    ParsedTransaction(
                        source = source,
                        instrument = InstrumentRef(
                            isin = isin,
                            name = schemeName,
                            folioMasked = folioMasked,
                        ),
                        type = type,
                        rawType = maskFoliosInText(
                            maskPansInText(txn.description),
                        ),
                        tradeDate = txn.date,
                        quantity = quantity,
                        price = txn.nav?.abs()?.takeIf { it.signum() > 0 },
                        // cas_pdf.py:1180 amt = abs(_dec(amount)):
                        // a bonus/segregation allotment printed
                        // with no amount is oracle amount 0 (no
                        // cash moved; cost_known=false below),
                        // not an unknown amount.
                        amount = signedAmount?.abs()
                            ?: if (raw in setOf("BONUS", "SEGREGATION")) {
                                BigDecimal.ZERO
                            } else {
                                null
                            },
                        currency = "INR",
                        panMasked = panMasked,
                        confidence = when {
                            // Generic-path cap: a misread ISIN must
                            // not sit above the review threshold.
                            isinBadCheckDigit -> 0.6
                            // cas_pdf.py:1022-1025: a scheme with
                            // no ISIN is kept by name (inst_key
                            // MF:<name>), not penalised; only an
                            // unnamed scheme is skipped there.
                            (isin != null || schemeName != null) &&
                                type != null -> 0.9
                            else -> 0.65
                        },
                        warnings = rowWarnings,
                        rawFields = sanitizeCasRawFields(
                            buildMap {
                                put("parserPath", "casparser-port")
                                put("mfRawType", raw)
                                signedUnits?.let {
                                    put("signedUnits", it.toPlainString())
                                }
                                signedAmount?.let {
                                    put("signedAmount", it.toPlainString())
                                }
                                txn.balance?.let {
                                    put("balance", it.toPlainString())
                                }
                                txn.dividendRate?.let {
                                    put("dividendRate", it.toPlainString())
                                }
                                if (reversal) {
                                    put("mfReversal", "true")
                                    put("casReversal", "true")
                                }
                                put("amc", amc)
                                put("rta", scheme.rta)
                                put("rtaCode", scheme.rtaCode)
                                scheme.advisor?.let { put("advisor", it) }
                                when (raw) {
                                    "BONUS" -> put("bonusCredit", "true")
                                    "SWITCH_OUT_MERGER" ->
                                        put("merger", "true")
                                    "SWITCH_IN_MERGER" -> {
                                        put("merger", "true")
                                        put("costKnown", "false")
                                        put("acquiredKnown", "false")
                                    }
                                    "SEGREGATION" -> {
                                        put("acquiredKnown", "false")
                                        if ((signedAmount?.abs()
                                                ?.signum() ?: 0) <= 0
                                        ) {
                                            put("costKnown", "false")
                                        }
                                    }
                                    "GIFT_IN", "GIFT_OUT" ->
                                        put("transferReason", "gift")
                                    "TRANSMISSION_IN", "TRANSMISSION_OUT" ->
                                        put("transferReason", "transmission")
                                }
                                if (raw in setOf(
                                        "GIFT_IN", "TRANSMISSION_IN",
                                    )
                                ) {
                                    put("costKnown", "false")
                                    put("acquiredKnown", "false")
                                }
                                txn.giftFolio?.let { gift ->
                                    maskAccountRef(gift)?.let {
                                        put("giftFolioMasked", it)
                                    }
                                    mfFolioIdentityHash(amc, gift)?.let {
                                        put("giftIdentityHash", it)
                                    }
                                }
                            },
                        ) + buildMap {
                            folioHash?.let { put("mfIdentityHash", it) }
                            mfFolioIdentityHashLegacy(amc, folio.folio)
                                ?.let { put("mfIdentityHashLegacy", it) }
                            panHash?.let { put("holderIdentityHash", it) }
                        },
                    ),
                )
            }
            val staged = MfCasStaged.emit(
                buffer,
                dropReprintedStampDuty =
                    source == SourceKind.KFINTECH_CAS,
            )
            transactions += staged.transactions
            warnings += staged.warnings
            skipped += staged.skippedRows
            cancelledLegs += staged.cancelledLegs

            // Snapshot / opening-lot gating (cas_pdf.py:1171-1253):
            // summary + no emitted -> opening lot; detailed CAMS/
            // KFintech -> closing snapshot for reconcile only, plus
            // a snapshot-reconcile opening holding when transactions
            // were emitted over a positive opening balance.
            val closeUnits = scheme.close.abs()
            var valuationDate = scheme.valuationDate
            if (valuationDate == LocalDate.of(1970, 1, 1)) {
                valuationDate = data.periodTo
            }
            val snapDate = valuationDate ?: data.periodTo
            val emitted = staged.transactions.count {
                it.rawFields["emitDropped"] != "true"
            }
            val summaryOpening = data.isSummary && emitted == 0 &&
                closeUnits.signum() > 0 && snapDate != null
            // Detailed zero-emitted = closing snapshot only,
            // no opening lot (cas_pdf.py:1218-1245 summary
            // gate; MFCentral exception is heuristic-only).
            val closingIsOpeningLot = summaryOpening
            val cost = scheme.valuationCost?.abs()
                ?.takeIf { it.signum() > 0 }
            val value = scheme.valuationValue.abs()
                .takeIf { it.signum() > 0 || data.isSummary }
            // cas_pdf.py:1316-1320 nav_val falls back to
            // cost_amt/close, cost_amt = real cost or (no cost
            // printed) valuation value. Value fallback prices the
            // lot only; costKnown stays false and costValue stays
            // absent (classified divergence, see gen_cas.py).
            val nav = scheme.valuationNav.abs().takeIf { it.signum() > 0 }
                ?: if (closingIsOpeningLot && closeUnits.signum() > 0) {
                    (cost ?: value?.takeIf { it.signum() > 0 })
                        ?.divide(closeUnits, 4, RoundingMode.HALF_UP)
                } else {
                    null
                }
            holdings += ParsedHolding(
                source = source,
                instrument = InstrumentRef(
                    isin = isin, name = schemeName,
                    folioMasked = folioMasked,
                ),
                quantity = closeUnits,
                averageCost = if (cost != null && closeUnits.signum() > 0) {
                    cost.divide(closeUnits, 4, RoundingMode.HALF_UP)
                } else {
                    null
                },
                price = nav,
                currentValue = value,
                asOfDate = snapDate,
                panMasked = panMasked,
                confidence = when {
                    isin != null && !isinCheckDigitValid(isin) -> 0.6
                    // cas_pdf.py:1022-1025: ISIN-less scheme kept
                    // by name/folio at full standing, not
                    // low-confidence (unnamed+ISIN-less is the
                    // only skip, handled above).
                    else -> 0.9
                },
                warnings = buildList {
                    if (isin != null && !isinCheckDigitValid(isin)) {
                        add(
                            "ISIN $isin fails its check digit; it may " +
                                "have been misread from the PDF - " +
                                "verify in review",
                        )
                    }
                    if (summaryOpening) {
                        add(
                            "Summary holding: imports as an opening " +
                                "lot with unknown purchase date/cost - " +
                                "verify in review",
                        )
                    }
                    // No ISIN-not-found warning: oracle keeps the
                    // scheme by name (cas_pdf.py:1022-1025).
                },
                rawFields = sanitizeCasRawFields(
                    buildMap {
                        put("parserPath", "casparser-port")
                        put("openingUnits", scheme.open.toPlainString())
                        put("closingUnits", scheme.close.toPlainString())
                        put(
                            "computedBalance",
                            scheme.closeCalculated.toPlainString(),
                        )
                        cost?.let { put("costValue", it.toPlainString()) }
                        data.periodFrom?.let {
                            put("periodStart", it.toString())
                        }
                        data.periodTo?.let { put("periodEnd", it.toString()) }
                        put(
                            "holdingKind",
                            if (summaryOpening) {
                                "summary-opening"
                            } else {
                                "closing"
                            },
                        )
                        put("openingLot", closingIsOpeningLot.toString())
                        put("amc", amc)
                        if (closingIsOpeningLot) {
                            put("costKnown", (cost != null).toString())
                            put("acquiredKnown", "false")
                            if (data.isSummary) put("summaryCas", "true")
                        }
                    },
                ) + buildMap {
                    folioHash?.let { put("mfIdentityHash", it) }
                    mfFolioIdentityHashLegacy(amc, folio.folio)
                        ?.let { put("mfIdentityHashLegacy", it) }
                    panHash?.let { put("holderIdentityHash", it) }
                },
            )
            if (!data.isSummary && emitted > 0 &&
                scheme.open.signum() > 0
            ) {
                holdings += ParsedHolding(
                    source = source,
                    instrument = InstrumentRef(
                        isin = isin, name = schemeName,
                        folioMasked = folioMasked,
                    ),
                    quantity = scheme.open.abs(),
                    asOfDate = data.periodFrom,
                    panMasked = panMasked,
                    confidence = if (isin != null &&
                        !isinCheckDigitValid(isin)
                    ) {
                        0.6
                    } else {
                        0.65
                    },
                    warnings = listOfNotNull(
                        if (isin != null && !isinCheckDigitValid(isin)) {
                            "ISIN $isin fails its check digit; it may " +
                                "have been misread from the PDF - " +
                                "verify in review"
                        } else {
                            null
                        },
                        "Opening unit balance (${scheme.open}) predates " +
                            "the statement period; snapshot reconcile " +
                            "only for CAMS/KFintech detailed CAS - " +
                            "opening lot needs review",
                    ),
                    rawFields = sanitizeCasRawFields(
                        buildMap {
                            put("parserPath", "casparser-port")
                            put("holdingKind", "snapshot-reconcile")
                            put("openingLot", "false")
                            put("snapshotReconcile", "true")
                            put("committable", "false")
                            put(
                                "openingUnits",
                                scheme.open.toPlainString(),
                            )
                            put("amc", amc)
                            put("costKnown", "false")
                            put("acquiredKnown", "false")
                            put(
                                "closingUnits",
                                scheme.close.toPlainString(),
                            )
                            data.periodFrom?.let {
                                put("periodStart", it.toString())
                            }
                            data.periodTo?.let {
                                put("periodEnd", it.toString())
                            }
                        },
                    ) + buildMap {
                        folioHash?.let { put("mfIdentityHash", it) }
                    mfFolioIdentityHashLegacy(amc, folio.folio)
                        ?.let { put("mfIdentityHashLegacy", it) }
                        panHash?.let { put("holderIdentityHash", it) }
                    },
                )
            }
        }
    }
    if (cancelledLegs.isNotEmpty()) {
        warnings += "${cancelledLegs.size} cancelled leg(s) recorded " +
            "for cross-statement matching; a stored copy will be " +
            "shown for removal in review"
    }
    val result = ParseResult(
        source = source,
        transactions = transactions,
        holdings = holdings,
        panMasked = firstPanMasked ?: maskPan(fallbackPanRaw),
        periodStart = data.periodFrom,
        periodEnd = data.periodTo,
        warnings = warnings.distinct(),
        skippedRows = skipped,
        cancelled = cancelledLegs.map { it.toModel() },
    )
    refuseOutOfRangeCas(result)
    return result
}

/**
 * Entry point: positioned atoms -> casparser detailed/summary port.
 * [sourceHint] is the caller's registrar guess when no watermark is
 * present; [fallbackPanRaw] is hashed/masked immediately and never
 * stored. Null = no casparser template matched; caller falls back
 * to the heuristic parser.
 */
fun parseCamsCasAtoms(
    positionedPages: List<List<CasPositionedAtom>>,
    sourceHint: SourceKind,
    fallbackPanRaw: String?,
): ParseResult? {
    if (positionedPages.all { it.isEmpty() }) return null
    val pages = clusterAtomsIntoPages(positionedPages)
    val headText = pages.take(2)
        .flatMap { it.lines }.joinToString("\n") { it.text }
    val source = detectCasFileType(headText) ?: sourceHint
    if (source !in setOf(SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS)) {
        return null
    }
    val isSummary = detectCasIsSummary(
        pages.firstOrNull()?.lines?.joinToString("\n") { it.text }.orEmpty(),
    )
    val data = when (isSummary) {
        true -> parseCamsSummary(pages)
        false -> parseCamsDetailed(pages)
        null -> {
            val detailed = parseCamsDetailed(pages)
            if (detailed.folios.any { it.schemes.isNotEmpty() }) {
                detailed
            } else {
                parseCamsSummary(pages)
            }
        }
    }
    return casDataToParseResult(data, source, fallbackPanRaw)
}
