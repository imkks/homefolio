package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/**
 * Depository parity helpers + the literal CDSL DPC9 port.
 *
 * Oracle: Chavanni `src/chavanni/core/ingest/parsers/cdsl_dpc9.py`
 * (read as static plain text), cited as `cdsl_dpc9.py:<line>` below.
 * Model-forced divergences only: Chavanni Decimal("0") price/amount
 * for "unknown" becomes null here (Model.kt unknown=null), raw PAN /
 * BO id are masked at parse (never stored), unknown record types are
 * warned+counted instead of silently ignored, and per-BO statement
 * date is used where Chavanni's 04-holding branch reads the global
 * `cur_stmt_date` (cdsl_dpc9.py:400-403) — the per-BO map it already
 * maintains for 07 rows (cdsl_dpc9.py:467) is the faithful intent.
 */

// ---------------------------------------------------------------------------
// X-mask canonicalisation (cdsl-faithful-port.md audit addendum)
// ---------------------------------------------------------------------------

private val X_MASK_RE = Regex("""^X+(.{1,4})$""")

/**
 * Canonical depository account mask: `••••••<last4>`, the form manual
 * accounts already store, so exact-string resolver matching does not
 * split one demat account into an X-masked and a bullet-masked twin.
 * Accepts a raw reference, an X-mask (`XXXXXXXXXXXX4321`) or an
 * already-canonical bullet mask. PAN masks (`XXXXX1234F`, 5 chars
 * after the Xs) never match [X_MASK_RE] and pass through untouched.
 */
fun canonicalDepositoryMask(rawOrMasked: String?): String? {
    val value = rawOrMasked?.trim()?.replace(Regex("""\s+"""), "") ?: return null
    if (value.isEmpty()) return null
    if (value.startsWith("•")) return value
    X_MASK_RE.matchEntire(value)?.let { return "••••••" + it.groupValues[1] }
    if (containsPan(value)) return maskPansInText(value)
    return "••••••" + value.takeLast(4)
}

/** Canonicalise every depository `accountMasked` in a parse result. */
internal fun ParseResult.withCanonicalDepositoryMasks(): ParseResult = copy(
    transactions = transactions.map {
        it.copy(accountMasked = canonicalDepositoryMask(it.accountMasked))
    },
    holdings = holdings.map {
        it.copy(accountMasked = canonicalDepositoryMask(it.accountMasked))
    },
)

// ---------------------------------------------------------------------------
// Positioned extraction, primary for depository text
// ---------------------------------------------------------------------------

/**
 * Positioned (casparser-style) extraction joins cells with a tab and
 * preserves blank cells. Flattening that to spaces destroys the one
 * thing position bought: which of Credit/Debit was blank. Convert
 * interior blank cells to an explicit nil token (`-`, already a
 * column placeholder in the legacy reader) before any flattening, so
 * column counts survive. Non-tabbed (flat) text passes through.
 */
internal fun positionedCellsToLines(text: String): String {
    if ('\t' !in text) return text
    return text.lines().joinToString("\n") { line ->
        if ('\t' !in line) {
            line
        } else {
            val cells = line.split('\t').map { it.trim() }
            val first = cells.indexOfFirst { it.isNotEmpty() }
            val last = cells.indexOfLast { it.isNotEmpty() }
            if (first < 0) {
                ""
            } else {
                cells.subList(first, last + 1)
                    .joinToString(" ") { it.ifEmpty { "-" } }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// cdsl_dpc9.py helpers, line for line
// ---------------------------------------------------------------------------

// cdsl_dpc9.py:32-40. Python \d and \w are Unicode by default.
// Do NOT use the Java (?U) UNICODE_CHARACTER_CLASS flag here:
// Android's ICU regex engine rejects it (U_REGEX_RULE_SYNTAX),
// which crashed v0.4.8 with ExceptionInInitializerError on first
// CAS import. Explicit Unicode classes mean the same on JVM and
// Android (a BO ID printed in Devanagari digits is a BO ID in
// Chavanni, not a name token).
private val DPC9_ISIN_RE = Regex("""^IN[A-Z0-9]{10}$""")
private val DPC9_BOID_RE =
    Regex("""^\p{Nd}{16}$""")
private val DPC9_DEMAT_NUMBER_RE = Regex("""^(?:\d{16}|IN\d{14})$""")
private val DPC9_DPID_RE =
    Regex("""^\p{Nd}{8}$""")
private val DPC9_ID_RE =
    Regex("""^(?:[A-Za-z]{1,5}[-_]?)?\p{Nd}[\p{L}\p{M}\p{N}\p{Pc}./-]*$""")
private val DPC9_PAN_RE = Regex("""^[A-Z]{5}\d{4}[A-Z]$""") // accounts.py:31

/** quality.py:229-231 normalize_demat_id. */
private fun normalizeDematId(value: String): String =
    value.replace(Regex("""[^A-Za-z0-9]+"""), "").uppercase()

/** accounts.py:167-169 normalize_demat_account. */
private fun normalizeDematAccount(value: String): String =
    normalizeDematId(value).ifEmpty { value.trim() }

/** cdsl_dpc9.py:60-64 _is_bo_token. */
private fun isBoToken(value: String): Boolean =
    DPC9_DEMAT_NUMBER_RE.matches(normalizeDematId(value))

/** cdsl_dpc9.py:67-69 _ends_open: last line has no line end. */
private fun endsOpen(text: String): Boolean =
    !text.endsWith("\n") && !text.endsWith("\r")

private val DPC9_DATE_FORMATS = listOf(
    // cdsl_dpc9.py:79 ("%d%m%Y", "%Y-%m-%d", "%d-%m-%Y", "%d/%m/%Y", "%d-%b-%Y")
    DateTimeFormatter.ofPattern("ddMMuuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd-MMM-uuuu", Locale.ENGLISH)
        .withResolverStyle(ResolverStyle.STRICT),
)

/** cdsl_dpc9.py:72-85 _parse_cdsl_date, incl. the cut-off guard. */
private fun parseCdslDate(value: String): LocalDate? {
    val s = value.trim()
    if (s.isEmpty()) return null
    // Cut off: "2026-10-3" may have been the 31st (cdsl_dpc9.py:76-77).
    if (Regex("""^\d{4}-""").containsMatchIn(s) &&
        !Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(s)
    ) {
        return null
    }
    val head = s.take(11).trim()
    for (fmt in DPC9_DATE_FORMATS) {
        try {
            return LocalDate.parse(head, fmt)
        } catch (_: Exception) {
            continue
        }
    }
    return try {
        LocalDate.parse(s.take(10))
    } catch (_: Exception) {
        null
    }
}

/** cdsl_dpc9.py:88-97 _dec (finite only; Homefolio parseDecimal is looser). */
private fun dpc9Dec(value: String?): BigDecimal? {
    val s = (value ?: "").replace(",", "").trim()
    if (s.isEmpty()) return null
    // Round 4: Python Decimal grammar also accepts an exponent
    // ("1E+2") and single underscores between digits ("1_000");
    // NaN/Infinity parse but fail the finite check. Mirror that
    // instead of skipping such a quantity as malformed.
    if (!Regex(
            """^[+-]?(?:\d(?:_?\d)*(?:\.(?:\d(?:_?\d)*)?)?""" +
                """|\.\d(?:_?\d)*)(?:[eE][+-]?\d(?:_?\d)*)?$""",
        ).matches(s)
    ) {
        return null
    }
    return s.replace("_", "").toBigDecimalOrNull()
}

// ledger/disclosure_rows.py:31 _GOVERNMENT_ISIN_RE.
private val GOVERNMENT_ISIN_RE = Regex(
    """^IN[0-8][0-9](?:19|20)[0-9]{2}[0-9A-Z][0-9]{3}$""",
)

// cdsl_dpc9.py:100-104 _BOND_NAME_RE
private val DPC9_BOND_NAME_RE = Regex(
    """\b(?:bond|bonds|debenture|debentures|ncd|ncds|tax\s*-?\s*free|g\s*-?\s*sec|treasury|sdl|t\s*-?\s*bill)\b""",
    RegexOption.IGNORE_CASE,
)

/**
 * cdsl_dpc9.py:107-122 _infer_kind. Round 4: `isin_security_kind`
 * (ledger/disclosure_rows.py:90-104) IS in the Chavanni tree, so
 * the share/trust branch is reproduced: a share/trust ISIN stays
 * equity even when its name carries a bond word. Only
 * `listed_fmv_for_isin` (a data table) has no on-device equivalent.
 */
private fun inferDpc9Kind(isin: String, name: String): String {
    val up = name.uppercase()
    // tranche_for_isin table, not the IN0020 prefix: every G-Sec
    // shares that prefix (instrument_kind.py is_mislabelled_gold_bond).
    if (isin.uppercase() in SGB_TRANCHE_ISINS ||
        "SGB" in up || "SOVEREIGN GOLD" in up
    ) return "sgb"
    if ("ETF" in up || "BEES" in up) return "etf"
    if (isin.startsWith("INF")) return "mutual_fund"
    val securityType = if (isin.length >= 9) isin.substring(7, 9) else ""
    val isShareOrTrust = isin.length == 12 &&
        ((isin.startsWith("INE") || isin.startsWith("IN9")) &&
            securityType == "01" ||
            isin.startsWith("INE") && securityType in setOf("23", "25"))
    if (isShareOrTrust) return "equity"
    // disclosure_rows.py:31 _GOVERNMENT_ISIN_RE via
    // is_government_security_isin, or a bond name -> custom.
    if (GOVERNMENT_ISIN_RE.matches(isin.uppercase()) ||
        DPC9_BOND_NAME_RE.containsMatchIn(name)
    ) return "custom"
    return "equity"
}

/** quality.py:374-398 is_bonus_credit, narration form, verbatim. */
private fun isBonusCreditText(text: String): Boolean {
    val norm = Regex("""[a-z0-9]+""").findAll(text.lowercase())
        .joinToString(" ") { it.value }
    // "Bonus Ltd" is a company, not a bonus issue.
    if (!Regex("""\bbonus\b(?! (?:ltd|limited|pvt|private|inc|llp|plc)\b)""")
            .containsMatchIn(norm)
    ) {
        return false
    }
    val corporate = Regex("""\b(?:corporate action|ca)\b""")
        .containsMatchIn(norm)
    val other = Regex(
        """\b(?:off\s*market|off\s*mk?t|market (?:purchase|sale|buy|sell|trade)""" +
            """|inter depository|\bidt\b|transfer|gift|pledge|transmission""" +
            """|clearing|pay ?in|pay ?out)\b""",
    ).containsMatchIn(norm)
    return corporate || !other
}

/** cdsl_dpc9.py:46-57 transfer_quality, as raw-field flags. */
private fun transferQuality(
    evType: TxType,
    narration: String,
    unclear: Boolean,
): Map<String, String> {
    if (evType != TxType.TRANSFER_IN) return emptyMap()
    val bonus = !unclear && narration.isNotEmpty() && isBonusCreditText(narration)
    return mapOf(
        "cost_known" to bonus.toString(),
        "acquired_known" to bonus.toString(),
    )
}

/** cdsl_dpc9.py:134-141 _is_class_text. */
private fun isClassText(text: String): Boolean {
    val value = text.trim()
    if (value.isEmpty()) return false
    return classifyDepositoryNarration(value) != DepositoryNarrationKind.UNKNOWN ||
        isBonusCreditText(value)
}

/** cdsl_dpc9.py:144-165 _remark_from. */
private fun remarkFrom(candidates: List<String>, name: String): Pair<String, Boolean> {
    val extras = mutableListOf<String>()
    for (cand in candidates) {
        val text = cand.trim()
        if (text.isEmpty() || text == name) continue
        if (DPC9_ID_RE.matches(text)) continue
        if (DPC9_ISIN_RE.matches(text.uppercase()) ||
            DPC9_PAN_RE.matches(text.uppercase())
        ) {
            continue
        }
        if (DPC9_BOID_RE.matches(text) || DPC9_DPID_RE.matches(text)) continue
        extras += text
    }
    val distinct = extras.distinct()
    if (distinct.isEmpty()) return "" to false
    val classed = distinct.filter { isClassText(it) }
    return if (classed.isNotEmpty()) {
        classed.joinToString(" ") to false
    } else {
        distinct.joinToString(" ") to true
    }
}

private data class Dpc9Txn(
    val isin: String,
    val name: String,
    val evType: TxType,
    val date: LocalDate,
    val qty: BigDecimal,
    val price: BigDecimal,
    val drcr: String,
    val narration: String,
    val unclear: Boolean,
)

/** cdsl_dpc9.py:183-249 _parse_dpc9_hybrid_fields. */
private fun parseDpc9HybridFields(parts: List<String>, currentName: String?): Dpc9Txn? {
    if (parts.size < 9) return null
    val isinIdx = parts.indexOfFirst { DPC9_ISIN_RE.matches(it.uppercase()) }
    if (isinIdx < 0) return null
    val isin = parts[isinIdx].uppercase()

    var primaryDrcr = ""
    var fallbackDrcr = ""
    var tDate: LocalDate? = null
    val nums = mutableListOf<Pair<Int, BigDecimal>>()
    val textFields = mutableListOf<Pair<Int, String>>()

    for ((i, raw) in parts.withIndex()) {
        if (i == 0 || i == isinIdx) continue
        val tok = raw.trim()
        if (tok.isEmpty()) continue
        val up = tok.uppercase()
        if (up in setOf("CR", "DR", "CREDIT", "DEBIT", "BUY", "SELL")) {
            if (primaryDrcr.isEmpty()) primaryDrcr = up
            continue
        }
        if (up in setOf("C", "D", "IN", "OUT")) {
            if (fallbackDrcr.isEmpty()) fallbackDrcr = up
            continue
        }
        val parsedD = parseCdslDate(tok)
        if (parsedD != null && !tok.all { it.isDigit() }) {
            if (tDate == null) tDate = parsedD
            continue
        }
        if (tok.length == 8 && tok.all { it.isDigit() } && parsedD != null &&
            parsedD.year in 1990..2100
        ) {
            if (tDate == null) tDate = parsedD
            continue
        }
        if (DPC9_BOID_RE.matches(tok) || DPC9_PAN_RE.matches(up) ||
            DPC9_DPID_RE.matches(tok)
        ) {
            continue
        }
        val decVal = dpc9Dec(tok)
        if (decVal != null) {
            nums += i to decVal.abs()
            continue
        }
        textFields += i to tok
    }

    val drcr = primaryDrcr.ifEmpty { fallbackDrcr }
    if (drcr.isEmpty() || nums.isEmpty() || tDate == null) return null
    // Skip a leading settlement/sequence integer (cdsl_dpc9.py:232-235).
    var usableNums = nums
    if (usableNums.size >= 3 && "." !in parts[usableNums[0].first]) {
        usableNums = usableNums.drop(1).toMutableList()
    }
    val qty = usableNums[0].second
    // A row that ends in its quantity was cut off (cdsl_dpc9.py:237-239).
    if (qty.signum() <= 0 || usableNums[0].first == parts.size - 1) return null
    val price = if (usableNums.size >= 2) usableNums[1].second else BigDecimal.ZERO

    val afterIsin = textFields.filter { it.first > isinIdx }
    var name = currentName ?: isin
    var nameIdx: Int? = null
    if (afterIsin.isNotEmpty()) {
        nameIdx = afterIsin[0].first
        name = afterIsin[0].second
    }
    val remarkPool = textFields
        .filter { it.first != nameIdx }
        .filter { it.first > isinIdx || !DPC9_ID_RE.matches(it.second) }
        .map { it.second }
    val classed = remarkPool.filter { isClassText(it) }
    val narration: String
    val unclear: Boolean
    if (classed.isNotEmpty()) {
        narration = classed.distinct().joinToString(" ")
        unclear = false
    } else {
        narration = remarkPool.distinct().joinToString(" ")
        unclear = remarkPool.isNotEmpty()
    }
    val evType = if (drcr in setOf("CR", "IN", "C", "BUY", "CREDIT")) {
        TxType.TRANSFER_IN
    } else {
        TxType.TRANSFER_OUT
    }
    return Dpc9Txn(isin, name, evType, tDate, qty, price, drcr, narration, unclear)
}

/** cdsl_dpc9.py:252-269 _parse_dpc9_positional_fields. */
private fun parseDpc9PositionalFields(
    parts: List<String>,
    isin: String?,
    name: String?,
): Dpc9Txn? {
    if (isin.isNullOrEmpty() || parts.size < 6) return null
    val tDate = parseCdslDate(parts[1]) ?: return null
    if (tDate.year !in 1990..2100) return null
    val narration = parts[2].trim()
    val drcr = parts[3].trim().uppercase()
    val qty = dpc9Dec(parts[4])
    val balance = dpc9Dec(parts[5])
    if (qty == null || qty.signum() <= 0 || balance == null) return null
    if (drcr !in setOf(
            "CR", "DR", "CREDIT", "DEBIT", "C", "D", "IN", "OUT", "BUY", "SELL",
        )
    ) {
        return null
    }
    val evType = if (drcr in setOf("CR", "IN", "C", "BUY", "CREDIT")) {
        TxType.TRANSFER_IN
    } else {
        TxType.TRANSFER_OUT
    }
    return Dpc9Txn(
        isin, name ?: isin, evType, tDate, qty.abs(), BigDecimal.ZERO,
        drcr, narration, unclear = false,
    )
}

private data class Dpc9Pending(
    val lineNo: Int,
    val boid: String,
    val txn: Dpc9Txn,
    val after: BigDecimal,
)

/**
 * cdsl_dpc9.py:297-322 `_rows_moving_no_units` (fcfc036 + 7f4f6f4),
 * transliterated: line numbers of one share's rows that leave its
 * balance unchanged (early pay-in mark/release). Trust the balance
 * column only when the opening balance is given, every other row
 * moves it by exactly its units in its direction, and the closing
 * balance agrees; with no closing balance at least one row must
 * move units. Otherwise keep every row.
 */
private fun rowsMovingNoUnits(
    rows: List<Dpc9Pending>,
    opening: BigDecimal?,
    closing: BigDecimal?,
): Set<Int> {
    if (opening == null) return emptySet()
    var balance: BigDecimal = opening
    val unchanged = mutableSetOf<Int>()
    var moved = false
    for (row in rows) {
        if (row.after.compareTo(balance) == 0) {
            unchanged += row.lineNo
            continue
        }
        val expected = if (row.txn.evType == TxType.TRANSFER_IN) {
            balance.add(row.txn.qty)
        } else {
            balance.subtract(row.txn.qty)
        }
        if (row.after.compareTo(expected) != 0) return emptySet()
        moved = true
        balance = row.after
    }
    if ((closing == null && !moved) ||
        (closing != null && closing.compareTo(balance) != 0)
    ) {
        return emptySet()
    }
    return unchanged
}

/**
 * cdsl_dpc9.py:325-640 parse_cdsl_dpc9, transliterated. Per-BO maps
 * (pan/stmt-date/coverage-start) key every row; snapshots aggregate
 * per (BO, ISIN, date); events keep per-account occurrence indices.
 * Positional rows wait in a per-share pending buffer so the
 * unchanged-balance skip above can check the running balance.
 */
internal fun parseCdslDpc9Literal(bytes: ByteArray): ParseResult {
    // csv_guard.py decode_statement_text: marked UTF-8 refused
    // when damaged; unmarked strict UTF-8 / Windows-1252.
    val text = decodeStatementText(bytes, "CDSL DPC9 statement")
    var curBoId = normalizeDematAccount("CDSL-DEMAT")
    var curStmtDate: LocalDate = LocalDate.now(ZoneId.of("Asia/Kolkata")) // today_ist()
    var curIsin: String? = null
    var curName: String? = null
    var curShareBad = false
    val panByBo = linkedMapOf<String, String>()
    val stmtDateByBo = linkedMapOf<String, LocalDate>()
    val covStartByBo = linkedMapOf<String, LocalDate>()
    val boOrder = mutableListOf<String>()
    fun registerBo(boid: String) {
        if (boid !in boOrder) boOrder += boid
    }

    val instrumentNames = linkedMapOf<String, String>()
    fun ensureInstrument(isin: String, name: String) {
        if (isin !in instrumentNames) instrumentNames[isin] = name.ifEmpty { isin }
    }
    // (bo, isin, date, units, value)
    val rawSnapshots =
        mutableListOf<DepTuple5<String, String, LocalDate, BigDecimal, BigDecimal?>>()
    val rawEvents = mutableListOf<Pair<String, Dpc9Txn>>()
    val warnings = mutableListOf<String>()
    var skipped = 0

    fun recordTxn(boid: String, txn: Dpc9Txn) {
        ensureInstrument(txn.isin, txn.name)
        val prevCs = covStartByBo[boid]
        if (prevCs == null || txn.date < prevCs) covStartByBo[boid] = txn.date
        rawEvents += boid to txn
    }

    // cdsl_dpc9.py:378-396 pending/opening/balances_ok/_flush_share.
    val pending = mutableListOf<Dpc9Pending>()
    var opening: BigDecimal? = null
    var balancesOk = true
    var unchangedRows = 0
    fun flushShare(closing: BigDecimal? = null) {
        val rows = pending.toList()
        val skip = if (balancesOk &&
            rows.map { it.boid }.distinct().size <= 1
        ) {
            rowsMovingNoUnits(rows, opening, closing)
        } else {
            emptySet()
        }
        pending.clear()
        opening = null
        balancesOk = true
        unchangedRows += skip.size
        for (row in rows) {
            if (row.lineNo !in skip) recordTxn(row.boid, row.txn)
        }
    }

    val lines = text.split(Regex("""\r\n|\r|\n"""))
    // Python splitlines() drops the trailing empty piece; match it so
    // line_no == len(lines) is the real last line (cdsl_dpc9.py:315).
    val effectiveLines = if (lines.size > 1 && lines.last().isEmpty() &&
        endsOpen(text).not()
    ) {
        lines.dropLast(1)
    } else {
        lines
    }
    for ((index, rawLine) in effectiveLines.withIndex()) {
        val lineNo = index + 1
        val line = rawLine.trim()
        val valueOpen = lineNo == effectiveLines.size && endsOpen(text)
        if (line.isEmpty()) continue
        val parts = line.split("~").map { it.trim() }
        // cdsl_dpc9.py:404-424 share-boundary handling, before the
        // record dispatch below.
        val rec = parts[0]
        if (rec == "03") {
            flushShare()
            if (parts.size >= 6 && parts[2].lowercase() == "opening balance") {
                opening = dpc9Dec(parts[5])
            }
        } else if (rec == "05" && parts.size >= 3 &&
            parts[2].lowercase() == "closing balance"
        ) {
            val closing = if (parts.size >= 6) dpc9Dec(parts[5]) else null
            // A closing balance cut off by a missing final newline
            // is still safe: it is used only when it equals the
            // running balance (7f4f6f4).
            if (closing == null) balancesOk = false
            flushShare(closing)
            registerBo(curBoId)
            continue
        } else if (rec != "04") {
            // Only a new account or share ends the rows cleanly;
            // any other row may move units.
            if (rec !in setOf("01", "02")) balancesOk = false
            flushShare()
        }
        when (parts[0]) {
            "01" -> if (parts.size >= 2) {
                curIsin = null
                curName = null
                curShareBad = false
                var rowPan: String? = null
                var rowDate: LocalDate? = null
                if (parts.size in 3..5) {
                    if (parts[1].isNotEmpty() && isBoToken(parts[1])) {
                        curBoId = normalizeDematAccount(parts[1])
                    }
                    if (parts[2].isNotEmpty()) {
                        val candPan = parts[2].uppercase()
                        if (DPC9_PAN_RE.matches(candPan)) rowPan = candPan
                    }
                    if (parts.size >= 4 && parts[3].isNotEmpty()) {
                        rowDate = parseCdslDate(parts[3])
                    }
                } else {
                    for (p in parts.drop(1)) {
                        val up = p.uppercase()
                        when {
                            DPC9_BOID_RE.matches(p) || isBoToken(p) ->
                                curBoId = normalizeDematAccount(p)
                            DPC9_PAN_RE.matches(up) -> rowPan = up
                            else -> {
                                val d = parseCdslDate(p)
                                if (d != null && d.year in 1990..2100) rowDate = d
                            }
                        }
                    }
                }
                registerBo(curBoId)
                if (rowPan != null) panByBo[curBoId] = rowPan
                if (rowDate != null) {
                    curStmtDate = rowDate
                    stmtDateByBo[curBoId] = rowDate
                }
            }
            "02", "03" -> {
                for (p in parts.drop(1)) {
                    val up = p.uppercase()
                    when {
                        DPC9_BOID_RE.matches(p) || isBoToken(p) ->
                            curBoId = normalizeDematAccount(p)
                        DPC9_PAN_RE.matches(up) -> panByBo[curBoId] = up
                    }
                }
                if (parts[0] == "02") {
                    curIsin = null
                    curName = null
                    curShareBad = false
                    val isinIdx = parts.indexOfFirst {
                        DPC9_ISIN_RE.matches(it.uppercase())
                    }
                    if (isinIdx >= 0) {
                        curIsin = parts[isinIdx].uppercase()
                        val nextName = parts.getOrNull(isinIdx + 1)?.trim().orEmpty()
                        curName = if (nextName.isNotEmpty() &&
                            !DPC9_ISIN_RE.matches(nextName.uppercase())
                        ) {
                            nextName
                        } else {
                            curIsin
                        }
                        ensureInstrument(curIsin!!, curName!!)
                    } else if (parts.drop(1).none {
                            DPC9_BOID_RE.matches(it) ||
                                DPC9_PAN_RE.matches(it.uppercase())
                        }
                    ) {
                        curShareBad = true
                    }
                }
                registerBo(curBoId)
            }
            "04" -> {
                if (parts.size < 4) {
                    balancesOk = false
                    warnings += "Line $lineNo: skipped incomplete DPC9 04 transaction row."
                    skipped++
                    continue
                }
                if (parts.size <= 7 && DPC9_ISIN_RE.matches(parts[1].uppercase())) {
                    balancesOk = false
                    flushShare()
                    registerBo(curBoId)
                    val isin = parts[1].uppercase()
                    val name = parts[2].ifEmpty { isin }
                    val units = dpc9Dec(parts[3])
                    if (units == null || parts.size < 5) {
                        warnings += "Line $lineNo: skipped DPC9 holding row with invalid units."
                        skipped++
                        continue
                    }
                    // Truncation guard (cdsl_dpc9.py:397): an open-ended
                    // last field may have lost digits; value is unknown.
                    val value = if (parts[4].isNotEmpty() &&
                        !(valueOpen && parts.size == 5)
                    ) {
                        dpc9Dec(parts[4])
                    } else {
                        null
                    }
                    val snapDate = (if (parts.size >= 6 && parts[5].isNotEmpty()) {
                        parseCdslDate(parts[5])
                    } else {
                        null
                    }) ?: stmtDateByBo[curBoId] ?: curStmtDate
                    ensureInstrument(isin, name)
                    rawSnapshots += DepTuple5(
                        curBoId, isin, snapDate, units.abs(),
                        value?.abs(),
                    )
                } else {
                    registerBo(curBoId)
                    val hasIsin = parts.any { DPC9_ISIN_RE.matches(it.uppercase()) }
                    val parsedTxn = when {
                        hasIsin -> {
                            balancesOk = false
                            flushShare()
                            parseDpc9HybridFields(parts, curName)
                        }
                        curIsin != null && !curShareBad ->
                            parseDpc9PositionalFields(parts, curIsin, curName)
                        else -> null
                    }
                    if (parsedTxn != null && !hasIsin) {
                        // Positional fields proved parts[5] is the
                        // balance-after (parseDpc9PositionalFields).
                        val after = dpc9Dec(parts[5])!!
                        if (valueOpen && parts.size == 6) balancesOk = false
                        pending += Dpc9Pending(lineNo, curBoId, parsedTxn, after)
                    } else {
                        balancesOk = false
                        when {
                            parsedTxn != null -> recordTxn(curBoId, parsedTxn)
                            hasIsin -> {
                                warnings += "Line $lineNo: skipped unparseable DPC9 04 transaction row."
                                skipped++
                            }
                            curShareBad || curIsin == null -> {
                                warnings += "Line $lineNo: skipped DPC9 04 transaction row: " +
                                    "its share line (02) can't be read."
                                skipped++
                            }
                            else -> {
                                warnings += "Line $lineNo: skipped unparseable DPC9 04 transaction row."
                                skipped++
                            }
                        }
                    }
                }
            }
            "05" -> if (parts.size >= 6) {
                registerBo(curBoId)
                if (DPC9_ISIN_RE.matches(parts[1].uppercase()) &&
                    parts[3].uppercase() in setOf(
                        "CR", "DR", "IN", "OUT", "C", "D", "BUY", "SELL",
                    )
                ) {
                    val isin = parts[1].uppercase()
                    val name = parts[2].ifEmpty { isin }
                    val drcr = parts[3].uppercase()
                    val tDate = parseCdslDate(parts[4])
                    val qtyDec = dpc9Dec(parts[5])
                    if (tDate == null || qtyDec == null ||
                        qtyDec.signum() == 0 || parts.size < 7
                    ) {
                        warnings += "Line $lineNo: skipped malformed DPC9 05 transaction row."
                        skipped++
                        continue
                    }
                    val qty = qtyDec.abs()
                    val price = if (parts.size >= 7 && parts[6].isNotEmpty()) {
                        (dpc9Dec(parts[6]) ?: BigDecimal.ZERO).abs()
                    } else {
                        BigDecimal.ZERO
                    }
                    val evType = if (drcr in setOf("CR", "IN", "C", "BUY")) {
                        TxType.TRANSFER_IN
                    } else {
                        TxType.TRANSFER_OUT
                    }
                    val extraTexts = parts.drop(7)
                        .filter { it.isNotEmpty() && dpc9Dec(it) == null }
                    val (narration, unclear) = remarkFrom(extraTexts, name)
                    recordTxn(
                        curBoId,
                        Dpc9Txn(isin, name, evType, tDate, qty, price, drcr, narration, unclear),
                    )
                } else {
                    val hasIsin = parts.any { DPC9_ISIN_RE.matches(it.uppercase()) }
                    val parsedTxn = if (hasIsin) {
                        parseDpc9HybridFields(parts, curName)
                    } else {
                        null
                    }
                    if (parsedTxn != null) {
                        recordTxn(curBoId, parsedTxn)
                    } else if (hasIsin) {
                        warnings += "Line $lineNo: skipped unparseable DPC9 05 transaction row."
                        skipped++
                    }
                }
            }
            "07" -> if (parts.size >= 4) {
                var rowBo = curBoId
                for (p in parts.drop(1)) {
                    if (DPC9_BOID_RE.matches(p) || isBoToken(p)) {
                        rowBo = normalizeDematAccount(p)
                        break
                    }
                }
                registerBo(rowBo)
                val isinIdx = parts.indexOfFirst {
                    DPC9_ISIN_RE.matches(it.uppercase())
                }
                if (isinIdx >= 0) {
                    val isin = parts[isinIdx].uppercase()
                    val nums = mutableListOf<Pair<Int, BigDecimal>>()
                    val texts = mutableListOf<String>()
                    var snapDate = stmtDateByBo[rowBo] ?: curStmtDate
                    for ((i, p) in parts.withIndex()) {
                        if (i == 0 || i == isinIdx || p.isEmpty()) continue
                        if (DPC9_BOID_RE.matches(p) ||
                            DPC9_PAN_RE.matches(p.uppercase()) ||
                            DPC9_DPID_RE.matches(p)
                        ) {
                            continue
                        }
                        val d = parseCdslDate(p)
                        if (d != null &&
                            (!p.all { it.isDigit() } ||
                                (p.length == 8 && d.year in 1990..2100))
                        ) {
                            snapDate = d
                            continue
                        }
                        val dv = dpc9Dec(p)
                        if (dv != null) nums += i to dv.abs() else texts += p
                    }
                    val last = parts.size - 1
                    if (nums.isEmpty() || nums[0].first == last) {
                        warnings += "Line $lineNo: skipped incomplete DPC9 07 holding row."
                        skipped++
                    } else {
                        val units = nums[0].second
                        // Truncation guard (cdsl_dpc9.py:486-488).
                        val value = if (nums.size >= 2 &&
                            !(valueOpen && nums[1].first == last)
                        ) {
                            nums[1].second
                        } else {
                            null
                        }
                        val name = texts.maxByOrNull { it.length } ?: isin
                        ensureInstrument(isin, name)
                        rawSnapshots += DepTuple5(rowBo, isin, snapDate, units, value)
                    }
                }
            }
            else -> {
                // Chavanni ignores unknown record types; Homefolio never
                // drops silently (documented intentional divergence).
                warnings += "Line $lineNo: unknown DPC9 record type " +
                    "'${maskPansInText(parts[0]).take(10)}' skipped"
                skipped++
            }
        }
    }
    flushShare()
    if (unchangedRows > 0) {
        warnings += "Skipped $unchangedRows row(s) that left the share " +
            "balance unchanged, such as early pay-in marks around a " +
            "sale. They moved no units."
        skipped += unchangedRows
    }
    if (boOrder.isEmpty()) boOrder += curBoId

    val seenOccByAcc = mutableMapOf<String, MutableMap<String, Int>>()
    val transactions = mutableListOf<ParsedTransaction>()
    for ((boId, txn) in rawEvents) {
        if (txn.qty.signum() <= 0) continue
        val accKey = "demat:CDSL:$boId" // accounts.py:144-146 account_key
        // cdsl_dpc9.py: (qty * price).quantize(Decimal("0.01")) --
        // Python's default context rounding is HALF_EVEN.
        val amount = txn.qty.multiply(txn.price)
            .setScale(2, RoundingMode.HALF_EVEN)
        val dedupKey = listOf(
            txn.evType.name, txn.isin, txn.date.toString(),
            txn.qty.stripTrailingZeros().toPlainString(),
            amount.stripTrailingZeros().toPlainString(),
        ).joinToString("|")
        val occMap = seenOccByAcc.getOrPut(accKey) { mutableMapOf() }
        val occ = occMap[dedupKey] ?: 0
        occMap[dedupKey] = occ + 1
        // cdsl_dpc9.py:168-180 _dpc9_detail
        val desc = txn.narration.ifEmpty { "CDSL DPC9 ${txn.drcr} ${txn.name}" }
        transactions += finishRow(
            ParsedTransaction(
                source = SourceKind.CDSL_CAS,
                instrument = InstrumentRef(
                    isin = txn.isin,
                    name = maskPansInText(instrumentNames[txn.isin] ?: txn.name),
                ),
                type = txn.evType,
                rawType = desc,
                tradeDate = txn.date,
                quantity = txn.qty,
                // Chavanni price/amount Decimal("0") = unknown -> null.
                price = txn.price.takeIf { it.signum() > 0 },
                amount = amount.takeIf { txn.price.signum() > 0 },
                currency = "INR",
                accountMasked = canonicalDepositoryMask(boId),
                panMasked = panByBo[boId]?.let(::maskPan),
                confidence = if (txn.unclear) 0.6 else 0.85,
                warnings = if (txn.unclear) {
                    listOf(
                        "Narration does not say whether this was a market " +
                            "trade or an off-market transfer; classify in review",
                    )
                } else {
                    emptyList()
                },
                notes = if (txn.narration.isNotEmpty()) {
                    "Narration: ${maskPansInText(txn.narration)}"
                } else {
                    null
                },
                rawFields = sanitizeRawFields(
                    buildMap {
                        put("cdsl_depository_txn", "true")
                        put("kind", inferDpc9Kind(txn.isin, txn.name))
                        put("occurrence_index", occ.toString())
                        if (txn.unclear) put("narration_unclear", "true")
                        putAll(transferQuality(txn.evType, txn.narration, txn.unclear))
                    },
                ),
            ),
        )
    }

    // cdsl_dpc9.py:525-545 snapshot aggregation (sum; value null if any null)
    val snapAgg = linkedMapOf<Triple<String, String, LocalDate>, Pair<BigDecimal, BigDecimal?>>()
    for (snap in rawSnapshots) {
        val key = Triple(snap.a, snap.b, snap.c)
        val prev = snapAgg[key]
        snapAgg[key] = if (prev == null) {
            snap.d to snap.e
        } else {
            (prev.first + snap.d) to
                if (snap.e != null) (prev.second ?: BigDecimal.ZERO) + snap.e else null
        }
    }
    val holdings = snapAgg.entries
        .sortedWith(compareBy({ it.key.first }, { it.key.second }, { it.key.third }))
        .map { (key, qtyValue) ->
            finishHolding(
                ParsedHolding(
                    source = SourceKind.CDSL_CAS,
                    instrument = InstrumentRef(
                        isin = key.second,
                        name = maskPansInText(
                            instrumentNames[key.second] ?: key.second,
                        ),
                    ),
                    quantity = qtyValue.first,
                    currentValue = qtyValue.second,
                    asOfDate = key.third,
                    accountMasked = canonicalDepositoryMask(key.first),
                    panMasked = panByBo[key.first]?.let(::maskPan),
                    confidence = 0.85,
                    rawFields = sanitizeRawFields(
                        mapOf(
                            "kind" to inferDpc9Kind(
                                key.second,
                                instrumentNames[key.second] ?: key.second,
                            ),
                        ),
                    ),
                ),
            )
        }

    if (transactions.isNotEmpty()) {
        warnings += "Depository statement rows carry quantities without execution " +
            "prices; cost basis is unknown unless a broker tradebook matches them"
    }
    val pansSeen = boOrder.mapNotNull { panByBo[it] }.distinct()
    if (pansSeen.size > 1) {
        warnings += "File contains ${pansSeen.size} PANs " +
            "(${pansSeen.mapNotNull(::maskPan).joinToString()}); " +
            "rows are attributed per BO account - verify holder attribution in review"
    }
    if (transactions.isEmpty() && holdings.isEmpty()) {
        warnings += "No DPC9 holdings/transaction rows recognised"
    }
    return ParseResult(
        source = SourceKind.CDSL_CAS,
        transactions = transactions,
        holdings = holdings,
        panMasked = boOrder.firstNotNullOfOrNull { panByBo[it] }?.let(::maskPan),
        periodStart = covStartByBo.values.minOrNull(),
        periodEnd = boOrder.mapNotNull { stmtDateByBo[it] }.maxOrNull()
            ?: curStmtDate.takeIf { boOrder.isNotEmpty() && stmtDateByBo.isNotEmpty() },
        warnings = warnings.map(::maskPansInText).distinct(),
        skippedRows = skipped,
    )
}

private data class DepTuple5<A, B, C, D, E>(
    val a: A,
    val b: B,
    val c: C,
    val d: D,
    val e: E,
)

// ---------------------------------------------------------------------------
// CDSL UDiFF / Easi CSV literal port (cdsl_dpc9.py:588-1240, detect
// cdsl_dpc9.py:1240-1305). Replaces the alias-heuristic tabular reader
// for CSV bytes whose head matches _is_cdsl_csv_head; XLSX keeps the
// tabular reader (Chavanni has no XLSX form of this statement).
// Model-forced divergences only: raw PAN/BO/counter-BO masked, Decimal
// 0 price/amount -> null, skippedRows counts warned skips + section
// transitions, and three named-warning supersets where Chavanni is
// silent (breakup-vs-total mismatch, exact-duplicate breakup row,
// negative legacy quantity) — quantities/types stay literal.
// ---------------------------------------------------------------------------

private val CDSL_PERIOD_RANGE_RE = Regex(
    """(\d{2}[-/]\d{2}[-/]\d{4}|\d{4}-\d{2}-\d{2})\s+to\s+""" +
        """(\d{2}[-/]\d{2}[-/]\d{4}|\d{4}-\d{2}-\d{2})""",
    RegexOption.IGNORE_CASE,
)

// cdsl_dpc9.py:606-613 _QUANTITY_COLUMNS
private val CDSL_QUANTITY_COLUMNS = listOf(
    "quantity", "total holding quantity", "holding quantity",
    "current balance", "free quantity", "locked quantity",
    "pledged quantity", "earmarked quantity",
)

// cdsl_dpc9.py:616-618 _ISO_UDIFF_DATE_RE
private val ISO_UDIFF_DATE_RE = Regex(
    """^(\d{4}-\d{2}-\d{2})(?:[T ](\d{2}:\d{2}:\d{2})(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})?)?$""",
)

/** cdsl_dpc9.py:621-635 _parse_iso_udiff_date, strict. */
private fun parseIsoUdiffDate(value: String): LocalDate? {
    val s = value.trim()
    if (s.isEmpty()) return null
    val m = ISO_UDIFF_DATE_RE.matchEntire(s) ?: return null
    return try {
        if (m.groupValues[2].isNotEmpty()) {
            // datetime.fromisoformat(s).date(): validate the time too.
            val time = m.groupValues[2].split(":").map { it.toInt() }
            if (time[0] > 23 || time[1] > 59 || time[2] > 59) return null
            LocalDate.parse(m.groupValues[1])
        } else {
            LocalDate.parse(m.groupValues[1])
        }
    } catch (_: Exception) {
        null
    }
}

// cdsl_dpc9.py:638-699 ISO code tables, verbatim.
private val ISO_EXCLUDED_ACCT_TYPES =
    setOf("PSB", "PLGB", "PLEEB", "ERMK", "PDV", "PDC", "PRC")
private val ISO_UNSUPPORTED_ACCT_TYPES = setOf("PB", "SFK")
private val ISO_MARKET_BOOKING_CODES = mapOf(
    "ONCR" to "ON-CR", "ONDR" to "ON-DR", "EPDR" to "EP-DR",
)
private val ISO_OFF_MARKET_BOOKING_CODES = mapOf(
    "OFCR" to "OF-CR", "OFDR" to "OF-DR",
    "IDTCR" to "Inter depository transfer CR",
    "IDTDR" to "Inter depository transfer DR",
    "IDTXFR" to "Inter depository transfer",
    "DST" to "Off market destat",
    "DMTCB" to "Off market demat credit",
    "DMTCC" to "Off market demat credit",
    "DMTCL" to "Off market demat credit (lock-in)",
    "IPO" to "IPO allotment",
    "BON" to "Bonus corporate action",
    "BONUS" to "Bonus corporate action",
)
private val ISO_CODE_EXPECTED_DIR = mapOf(
    "ONCR" to TxType.TRANSFER_IN, "OFCR" to TxType.TRANSFER_IN,
    "IDTCR" to TxType.TRANSFER_IN, "DST" to TxType.TRANSFER_IN,
    "DMTCB" to TxType.TRANSFER_IN, "DMTCC" to TxType.TRANSFER_IN,
    "DMTCL" to TxType.TRANSFER_IN, "IPO" to TxType.TRANSFER_IN,
    "BON" to TxType.TRANSFER_IN, "BONUS" to TxType.TRANSFER_IN,
    "ONDR" to TxType.TRANSFER_OUT, "EPDR" to TxType.TRANSFER_OUT,
    "OFDR" to TxType.TRANSFER_OUT, "IDTDR" to TxType.TRANSFER_OUT,
)
private val ISO_INTERNAL_BOOKING_CODES =
    setOf("LIR", "PLGS", "DRPSB", "PLGC", "PLGA", "ERMK")
private val ISO_SOT_CRITICAL_COLS = setOf(
    "src", "bnfclownrid", "isin", "execdt", "cdtdbtind", "possbookd",
    "accttp", "bookgnrrtncd", "sctiessttlmtxid", "cntrbnfclownrid",
    "txnid", "ordrref", "rmks", "rjctnrsncd", "stmtfrmdt", "stmttodt",
    "txndesc",
)
private val ISO_SOH_CRITICAL_COLS = setOf(
    "src", "bnfclownrid", "isin", "rcrdtp", "curbal", "stmtdt",
)

/** cdsl_dpc9.py:702-720 _detect_csv_section. */
private fun detectCdslCsvSection(normCells: List<String>): String? {
    val cellSet = normCells.toSet()
    if ("isin" !in cellSet) return null
    if (setOf("bnfclownrid", "execdt", "cdtdbtind", "possbookd")
            .all { it in cellSet }
    ) return "sot_iso"
    if (setOf("bnfclownrid", "curbal", "stmtdt").all { it in cellSet }) {
        return "soh_iso"
    }
    if ("debit/credit" in cellSet || "dr/cr" in cellSet ||
        "txn date" in cellSet || "transaction date" in cellSet
    ) return "sot"
    if ("total holding quantity" in cellSet ||
        "free quantity" in cellSet || "current balance" in cellSet ||
        "holding quantity" in cellSet
    ) return "soh"
    return null
}

/**
 * cdsl_dpc9.py:723-760 _iso_sot_narration:
 * (display_desc, settlement_narration, unclear).
 */
private fun isoSotNarration(
    bookgCd: String,
    txnDesc: String,
    rmks: String,
    evType: TxType,
): Triple<String, String, Boolean> {
    val code = bookgCd.trim().uppercase()
    val descClean = txnDesc.trim()
    val rmksClean = rmks.trim()
    val display = descClean.ifEmpty { rmksClean }

    val expectedDir = ISO_CODE_EXPECTED_DIR[code]
    if (expectedDir != null && expectedDir != evType) {
        return Triple(display.ifEmpty { code }, display.ifEmpty { code }, true)
    }
    if (code in ISO_MARKET_BOOKING_CODES) {
        val norm = ISO_MARKET_BOOKING_CODES.getValue(code)
        if (descClean.isNotEmpty()) {
            val descCls = classifyDepositoryNarration(descClean)
            if (descCls == DepositoryNarrationKind.OFF_MARKET ||
                isBonusCreditText(descClean)
            ) {
                return Triple(descClean, descClean, true)
            }
        }
        val narr = if (descClean.isNotEmpty()) "$norm: $descClean" else norm
        return Triple(display.ifEmpty { norm }, narr, false)
    }
    if (code in ISO_OFF_MARKET_BOOKING_CODES) {
        val norm = ISO_OFF_MARKET_BOOKING_CODES.getValue(code)
        if (descClean.isNotEmpty()) {
            val descCls = classifyDepositoryNarration(descClean)
            if (descCls == DepositoryNarrationKind.MARKET) {
                return Triple(descClean, descClean, true)
            }
        }
        val narr = if (descClean.isNotEmpty()) "$norm: $descClean" else norm
        return Triple(display.ifEmpty { norm }, narr, false)
    }
    if (descClean.isNotEmpty()) {
        val cls = classifyDepositoryNarration(descClean)
        return if (cls != DepositoryNarrationKind.UNKNOWN ||
            isBonusCreditText(descClean)
        ) {
            Triple(descClean, descClean, false)
        } else {
            Triple(descClean, descClean, true)
        }
    }
    // Arbitrary remarks alone never authorize settlement/bonus.
    if (rmksClean.isNotEmpty()) return Triple(rmksClean, "", true)
    return Triple("", "", true)
}

/**
 * Python csv.reader equivalent: comma delimiter, quoted fields with
 * "" escapes and embedded newlines, lenient stray quotes, exact row
 * widths and blank rows preserved (CsvParser pads ragged rows, which
 * would destroy the ISO exact-width guard).
 */
private fun pythonCsvRows(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var fields = mutableListOf<String>()
    val field = StringBuilder()
    var inQuotes = false
    var fieldStarted = false
    var i = 0
    fun endField() {
        fields += field.toString()
        field.setLength(0)
        fieldStarted = false
    }
    fun endRecord() {
        endField()
        rows += fields.toList()
        fields = mutableListOf()
    }
    while (i < text.length) {
        val ch = text[i]
        if (inQuotes) {
            when {
                ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                    field.append('"'); i += 2
                }
                ch == '"' -> { inQuotes = false; i++ }
                else -> { field.append(ch); i++ }
            }
            continue
        }
        when {
            ch == '"' && !fieldStarted && field.isEmpty() -> {
                inQuotes = true; fieldStarted = true; i++
            }
            ch == ',' -> { endField(); i++ }
            ch == '\r' || ch == '\n' -> {
                if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                i++
                endRecord()
            }
            else -> { field.append(ch); fieldStarted = true; i++ }
        }
    }
    if (field.isNotEmpty() || fields.isNotEmpty() || fieldStarted) endRecord()
    return rows
}

/** cdsl_dpc9.py _is_cdsl_csv_head (head already lowercased). */
private fun isCdslCsvHead(head: String): Boolean {
    // Only the first 25 rows decide: the section scan and the
    // 3+-cell guard both read rows[:25], so a wide row buried
    // below 25 single-cell lines does not claim the file. The
    // substring checks below read the whole head, as in Chavanni.
    val rows = pythonCsvRows(head).take(25)
    for (row in rows) {
        val norm = row.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (detectCdslCsvSection(norm) in setOf("sot_iso", "soh_iso")) {
            return true
        }
    }
    if (rows.none { it.size >= 3 }) return false
    if ("central depository services" in head || "bo id" in head ||
        "boid" in head
    ) {
        if ("isin" in head || "holding" in head ||
            "debit/credit" in head || "dr/cr" in head
        ) return true
    }
    if ("free quantity" in head || "total holding quantity" in head) {
        return true
    }
    if ("isin" in head && ("debit/credit" in head || "dr/cr" in head) &&
        ("txn date" in head || "transaction date" in head ||
            "settlement id" in head)
    ) return true
    return false
}

/**
 * cdsl_dpc9.py detect_csv head check (filename unknown here), on a
 * csv_guard decode_head_text head so a UTF-16 or Windows-1252 CDSL
 * CSV is still claimed.
 */
internal fun looksLikeCdslCsv(bytes: ByteArray): Boolean =
    isCdslCsvHead(decodeHeadText(bytes, 32768).lowercase())

private data class CdslCsvEvent(
    val boId: String,
    val isin: String,
    val evType: TxType,
    val date: LocalDate,
    val qty: BigDecimal,
    val desc: String,
    val detail: Map<String, String>,
    val extRef: String?,
    val lineNo: Int,
    val rowWarnings: List<String> = emptyList(),
)

/** cdsl_dpc9.py:763-1237 parse_cdsl_csv, transliterated. */
internal fun parseCdslCsvLiteral(bytes: ByteArray): ParseResult {
    // csv_guard.py decode_statement_text (see DPC9 above).
    val text = decodeStatementText(bytes, "CDSL CSV statement")
    val rows = pythonCsvRows(text)
    val openRow = if (endsOpen(text)) rows.size else null
    val openNumber = openRow != null && !text.endsWith("\"")

    var curBoId = normalizeDematAccount("CDSL-DEMAT")
    val panByBo = linkedMapOf<String, String>()
    val holderByBo = linkedMapOf<String, String>()
    val covStartByBo = linkedMapOf<String, LocalDate>()
    val covEndByBo = linkedMapOf<String, LocalDate>()
    val boOrder = mutableListOf<String>()
    fun registerBo(boid: String) {
        if (boid !in boOrder) boOrder += boid
    }

    val instrumentNames = linkedMapOf<String, String>()
    fun ensureInstrument(isin: String, name: String) {
        if (isin !in instrumentNames) instrumentNames[isin] = name.ifEmpty { isin }
    }
    val rawEvents = mutableListOf<CdslCsvEvent>()
    // (bo, isin, snapDate?, qty, value)
    val rawSnapshots =
        mutableListOf<DepTuple5<String, String, LocalDate?, BigDecimal, BigDecimal?>>()
    val snapshotWarnings =
        mutableMapOf<Pair<String, String>, MutableList<String>>()
    val isoSohRows =
        linkedMapOf<Triple<String, String, LocalDate>, MutableList<Pair<String, BigDecimal>>>()
    val isoSohTainted = mutableSetOf<Triple<String, String, LocalDate>>()
    val warnings = mutableListOf<String>()
    var isoModeSeen = false
    var isoSkippedInternal = 0
    var isoSkippedRejected = 0
    var skipped = 0

    var section: String? = null
    var headers: List<String> = emptyList()
    var sawSection = false

    for ((index, row) in rows.withIndex()) {
        val lineNo = index + 1
        val cells = row.map { it.trim() }
        if (cells.all { it.isEmpty() }) {
            if (section !in setOf("sot_iso", "soh_iso")) {
                section = null
                headers = emptyList()
            }
            continue
        }
        val normCells = cells.map { it.lowercase() }

        // Seamless SOT/SOH transition even without a blank row.
        val newSec = detectCdslCsvSection(normCells)
        if (newSec != null) {
            if (sawSection) skipped++ // section transition, model count
            sawSection = true
            section = newSec
            headers = normCells
            if (newSec in setOf("sot_iso", "soh_iso")) isoModeSeen = true
            continue
        }

        if (section == null) {
            val first = normCells.firstOrNull().orEmpty()
            if (first in setOf("bo id", "boid", "demat account") &&
                cells.size >= 2 && cells[1].isNotEmpty()
            ) {
                curBoId = normalizeDematAccount(cells[1])
                registerBo(curBoId)
                continue
            }
            if (first in setOf("client name", "holder name", "name") &&
                cells.size >= 2 && cells[1].isNotEmpty()
            ) {
                holderByBo[curBoId] = cells[1].trim()
                continue
            }
            if (first == "pan" && cells.size >= 2 &&
                DPC9_PAN_RE.matches(cells[1].uppercase())
            ) {
                panByBo[curBoId] = cells[1].uppercase()
                continue
            }
            if (first in setOf("period", "statement period") &&
                cells.size >= 2 && cells[1].isNotEmpty()
            ) {
                CDSL_PERIOD_RANGE_RE.find(cells[1])?.let { m ->
                    parseCdslDate(m.groupValues[1])?.let {
                        covStartByBo[curBoId] = it
                    }
                    parseCdslDate(m.groupValues[2])?.let {
                        covEndByBo[curBoId] = it
                    }
                }
                continue
            }
            if (first in setOf(
                    "statement date", "as on date", "holding date", "as of",
                ) && cells.size >= 2 && cells[1].isNotEmpty()
            ) {
                parseCdslDate(cells[1])?.let { covEndByBo[curBoId] = it }
                continue
            }
            for (c in cells) {
                when {
                    DPC9_BOID_RE.matches(c) || isBoToken(c) -> {
                        curBoId = normalizeDematAccount(c)
                        registerBo(curBoId)
                    }
                    DPC9_PAN_RE.matches(c.uppercase()) ->
                        panByBo[curBoId] = c.uppercase()
                    "to" in c.lowercase() -> {
                        CDSL_PERIOD_RANGE_RE.find(c)?.let { m ->
                            parseCdslDate(m.groupValues[1])?.let {
                                if (curBoId !in covStartByBo) {
                                    covStartByBo[curBoId] = it
                                }
                            }
                            parseCdslDate(m.groupValues[2])?.let {
                                if (curBoId !in covEndByBo) {
                                    covEndByBo[curBoId] = it
                                }
                            }
                        }
                    }
                }
            }
            continue
        }

        if (section in setOf("sot_iso", "soh_iso")) {
            // Exact record width: truncated rows / unquoted commas can
            // never shift AcctTp/BookgNrrtnCd/RjctnRsnCd/TxnDesc/StmtDt.
            if (cells.size != headers.size) {
                warnings += "Row $lineNo: skipped a malformed CDSL UDiFF " +
                    "row (column count mismatch)."
                skipped++
                continue
            }
            if (lineNo == openRow) {
                val lastCol = headers[headers.size - 1]
                val critical = if (section == "sot_iso") {
                    ISO_SOT_CRITICAL_COLS
                } else {
                    ISO_SOH_CRITICAL_COLS
                }
                if (lastCol in critical && openNumber) {
                    warnings += "Row $lineNo: skipped an incomplete last " +
                        "CDSL UDiFF row."
                    skipped++
                    continue
                }
            }
            val rowMap = linkedMapOf<String, String>()
            for (i in headers.indices) {
                if (headers[i].isNotEmpty()) rowMap[headers[i]] = cells[i]
            }
            val srcVal = rowMap["src"].orEmpty().trim().uppercase()
            if (srcVal.isNotEmpty() && srcVal != "CDSL") {
                warnings += "Row $lineNo: skipped unsupported depository " +
                    "source '$srcVal' in CDSL UDiFF file."
                skipped++
                continue
            }
            val rawBo = normalizeDematId(rowMap["bnfclownrid"].orEmpty().trim())
            if (!DPC9_BOID_RE.matches(rawBo)) {
                warnings += "Row $lineNo: skipped CDSL UDiFF row with " +
                    "missing or non-CDSL BO ID."
                skipped++
                continue
            }
            val isin = rowMap["isin"].orEmpty().trim().uppercase()
            if (!DPC9_ISIN_RE.matches(isin)) {
                warnings += "Row $lineNo: skipped CDSL UDiFF row with invalid ISIN."
                skipped++
                continue
            }
            val rowBo = normalizeDematAccount(rawBo)

            if (section == "sot_iso") {
                val rjct = rowMap["rjctnrsncd"].orEmpty().trim().uppercase()
                if (rjct.isNotEmpty() && rjct != "DFT") {
                    isoSkippedRejected++
                    skipped++
                    continue
                }
                val acctTp = rowMap["accttp"].orEmpty().trim().uppercase()
                val bookgCd = rowMap["bookgnrrtncd"].orEmpty().trim().uppercase()
                if (acctTp in ISO_EXCLUDED_ACCT_TYPES ||
                    bookgCd in ISO_INTERNAL_BOOKING_CODES
                ) {
                    isoSkippedInternal++
                    skipped++
                    continue
                }
                if (acctTp in ISO_UNSUPPORTED_ACCT_TYPES) {
                    warnings += "Row $lineNo ($isin): skipped unsupported " +
                        "CDSL UDiFF balance type '$acctTp'."
                    skipped++
                    continue
                }
                if (acctTp == "LB") {
                    if (bookgCd !in ISO_MARKET_BOOKING_CODES &&
                        bookgCd !in ISO_OFF_MARKET_BOOKING_CODES
                    ) {
                        warnings += "Row $lineNo ($isin): skipped lock-in " +
                            "balance row with unrecognized booking code '$bookgCd'."
                        skipped++
                        continue
                    }
                } else if (acctTp != "CB") {
                    if (bookgCd !in ISO_MARKET_BOOKING_CODES &&
                        bookgCd !in ISO_OFF_MARKET_BOOKING_CODES
                    ) {
                        warnings += "Row $lineNo ($isin): skipped CDSL " +
                            "UDiFF row with unsupported balance type '$acctTp'."
                        skipped++
                        continue
                    }
                }
                val tDate = parseIsoUdiffDate(rowMap["execdt"].orEmpty())
                val drcr = rowMap["cdtdbtind"].orEmpty().trim().uppercase()
                val qty = dpc9Dec(rowMap["possbookd"])
                if (tDate == null || qty == null || qty.signum() <= 0) {
                    warnings += "Row $lineNo ($isin): skipped malformed " +
                        "CDSL UDiFF SOT row."
                    skipped++
                    continue
                }
                val evType = when (drcr) {
                    "C", "CR" -> TxType.TRANSFER_IN
                    "D", "DR" -> TxType.TRANSFER_OUT
                    else -> {
                        warnings += "Row $lineNo ($isin): skipped " +
                            "unsupported CDSL UDiFF direction marker '$drcr'."
                        skipped++
                        continue
                    }
                }
                var stmtFrom = parseIsoUdiffDate(rowMap["stmtfrmdt"].orEmpty())
                var stmtTo = parseIsoUdiffDate(rowMap["stmttodt"].orEmpty())
                if (stmtFrom != null && stmtTo != null && stmtFrom > stmtTo) {
                    warnings += "Row $lineNo ($isin): ignored reversed " +
                        "statement period $stmtFrom to $stmtTo."
                    stmtFrom = null
                    stmtTo = null
                }
                registerBo(rowBo)
                ensureInstrument(isin, isin)
                if (stmtFrom != null &&
                    (rowBo !in covStartByBo || stmtFrom < covStartByBo.getValue(rowBo))
                ) {
                    covStartByBo[rowBo] = stmtFrom
                }
                val endCandidate = stmtTo ?: tDate
                if (rowBo !in covEndByBo ||
                    endCandidate > covEndByBo.getValue(rowBo)
                ) {
                    covEndByBo[rowBo] = endCandidate
                }
                val settleId = rowMap["sctiessttlmtxid"].orEmpty().trim()
                val txnId = rowMap["txnid"].orEmpty().trim()
                val ordrRef = rowMap["ordrref"].orEmpty().trim()
                val counterBo = rowMap["cntrbnfclownrid"].orEmpty().trim()
                val txnDesc = rowMap["txndesc"].orEmpty().trim()
                val rmks = rowMap["rmks"].orEmpty().trim()
                val (displayDesc, settleNarr, unclear) =
                    isoSotNarration(bookgCd, txnDesc, rmks, evType)
                val desc = displayDesc.ifEmpty { "CDSL $drcr $isin" }
                val detail = linkedMapOf(
                    "cdsl_depository_txn" to "true",
                    "description" to desc,
                )
                if (settleNarr.isNotEmpty()) detail["narration"] = settleNarr
                if (unclear) detail["narration_unclear"] = "true"
                if (acctTp.isNotEmpty()) detail["acct_tp"] = acctTp
                if (bookgCd.isNotEmpty()) {
                    detail["booking_narration_code"] = bookgCd
                }
                if (settleId.isNotEmpty()) detail["settlement_id"] = settleId
                if (txnId.isNotEmpty()) detail["txn_id"] = txnId
                if (ordrRef.isNotEmpty()) detail["order_ref"] = ordrRef
                if (counterBo.isNotEmpty()) {
                    // Masked: Homefolio never stores a raw BO id.
                    detail["counter_bo_id"] =
                        canonicalDepositoryMask(counterBo).orEmpty()
                }
                if (txnDesc.isNotEmpty()) detail["txn_desc"] = txnDesc
                if (rmks.isNotEmpty()) detail["remarks"] = rmks
                // external_ref = settlement id only, so legacy/ISO
                // re-imports of the same transaction deduplicate.
                rawEvents += CdslCsvEvent(
                    rowBo, isin, evType, tDate, qty.abs(), desc, detail,
                    settleId.ifEmpty { null }, lineNo,
                )
                continue
            }

            // section == "soh_iso"
            val snapD = parseIsoUdiffDate(rowMap["stmtdt"].orEmpty())
            if (snapD == null) {
                warnings += "Row $lineNo ($isin): skipped CDSL UDiFF SOH " +
                    "row with invalid StmtDt."
                skipped++
                continue
            }
            val rcrdTp = rowMap["rcrdtp"].orEmpty().trim().uppercase()
            if (rcrdTp !in setOf("S", "B")) {
                warnings += "Row $lineNo ($isin): skipped CDSL UDiFF SOH " +
                    "row with unsupported RcrdTp '$rcrdTp'."
                skipped++
                continue
            }
            val curBal = dpc9Dec(rowMap["curbal"])
            if (curBal == null || curBal.signum() < 0) {
                if (rcrdTp == "B") {
                    isoSohTainted += Triple(rowBo, isin, snapD)
                }
                warnings += "Row $lineNo ($isin): skipped CDSL UDiFF SOH " +
                    "row with invalid CurBal."
                skipped++
                continue
            }
            isoSohRows.getOrPut(Triple(rowBo, isin, snapD)) { mutableListOf() } +=
                rcrdTp to curBal
            continue
        }

        // Legacy sot/soh sections.
        val rowMap = linkedMapOf<String, String>()
        for (i in 0 until minOf(headers.size, cells.size)) {
            if (headers[i].isNotEmpty()) rowMap[headers[i]] = cells[i]
        }
        val isin = rowMap["isin"].orEmpty().trim().uppercase()
        if (!DPC9_ISIN_RE.matches(isin)) {
            // Might be a sub-header banner between sections.
            if (lineNo == openRow) {
                warnings += "Row $lineNo: skipped an incomplete last row."
                skipped++
            }
            continue
        }
        // Columns read in full; a cut-off last cell may have lost digits.
        val whole = headers.take(maxOf(cells.size - 1, 0)).toMutableSet()
        if (cells.size >= headers.size &&
            !(lineNo == openRow && openNumber)
        ) {
            whole += headers
        }
        if (!whole.containsAll(CDSL_QUANTITY_COLUMNS.filter { it in headers })) {
            warnings += "Row $lineNo ($isin): skipped an incomplete row."
            skipped++
            continue
        }
        val rowBoRaw = listOf(rowMap["bo id"], rowMap["boid"])
            .firstOrNull { !it.isNullOrEmpty() } ?: curBoId
        val rowBo = normalizeDematAccount(rowBoRaw.trim().ifEmpty { curBoId })
        registerBo(rowBo)
        val name = listOf(
            rowMap["security description"], rowMap["security name"],
            rowMap["company name"],
        ).firstOrNull { !it.isNullOrEmpty() }?.trim() ?: isin
        ensureInstrument(isin, name)

        if (section == "sot") {
            val tDateStr = listOf(rowMap["txn date"], rowMap["transaction date"])
                .firstOrNull { !it.isNullOrEmpty() }.orEmpty().trim()
            val tDate = parseCdslDate(tDateStr)
            val drcr = listOf(rowMap["debit/credit"], rowMap["dr/cr"])
                .firstOrNull { !it.isNullOrEmpty() }.orEmpty().trim().uppercase()
            val qty = dpc9Dec(rowMap["quantity"])
            if (tDate == null || qty == null || qty.signum() == 0) {
                warnings += "Row $lineNo ($isin): skipped malformed CDSL SOT row."
                skipped++
                continue
            }
            val evType = when (drcr) {
                "CR", "C", "CREDIT", "IN" -> TxType.TRANSFER_IN
                "DR", "D", "DEBIT", "OUT" -> TxType.TRANSFER_OUT
                else -> {
                    warnings += "Row $lineNo ($isin): skipped unsupported " +
                        "Debit/Credit marker '$drcr'."
                    skipped++
                    continue
                }
            }
            val settleId = rowMap["settlement id"].orEmpty().trim()
            val counterBo = rowMap["counter party bo id"].orEmpty().trim()
            val descRaw = rowMap["description"].orEmpty()
            val desc = descRaw.ifEmpty { "CDSL $drcr $name" }.trim()
            val detail = linkedMapOf(
                "cdsl_depository_txn" to "true",
                "description" to desc,
            )
            // The statement's own words only, so market vs off-market
            // classification never reads the placeholder.
            if (descRaw.trim().isNotEmpty()) detail["narration"] = desc
            if (settleId.isNotEmpty()) detail["settlement_id"] = settleId
            if (counterBo.isNotEmpty()) {
                detail["counter_bo_id"] =
                    canonicalDepositoryMask(counterBo).orEmpty()
            }
            val rowWarnings = mutableListOf<String>()
            if (qty.signum() < 0) {
                rowWarnings += "Negative quantity read as its magnitude; " +
                    "direction taken from the Debit/Credit marker"
            }
            val descLower = desc.lowercase()
            if (listOf("pledge", "unpledge", "earmark", "freeze", "unfreeze")
                    .any { it in descLower }
            ) {
                rowWarnings += "Pledge/earmark/freeze narration: ownership " +
                    "does not change; verify in review"
            }
            rawEvents += CdslCsvEvent(
                rowBo, isin, evType, tDate, qty.abs(), desc, detail,
                settleId.ifEmpty { null }, lineNo, rowWarnings,
            )
            if (rowBo !in covEndByBo || tDate > covEndByBo.getValue(rowBo)) {
                covEndByBo[rowBo] = tDate
            }
        } else if (section == "soh") {
            val totalRaw = listOf(
                rowMap["total holding quantity"], rowMap["holding quantity"],
                rowMap["current balance"],
            ).firstOrNull { !it.isNullOrEmpty() }
            var totalQty = dpc9Dec(totalRaw)
            val parts = listOf(
                "free quantity", "locked quantity", "pledged quantity",
                "earmarked quantity",
            ).map { dpc9Dec(rowMap[it]) ?: BigDecimal.ZERO }
            if (totalQty == null) {
                totalQty = parts.fold(BigDecimal.ZERO) { a, v -> a + v }
            }
            val valueColumn = listOf(
                "market value (inr)", "market value", "value",
            ).firstOrNull { !rowMap[it].isNullOrEmpty() }
            val mktVal = if (valueColumn != null && valueColumn in whole) {
                dpc9Dec(rowMap[valueColumn])
            } else {
                null
            }
            val snapKey = rowBo to isin
            val partsSum = parts.fold(BigDecimal.ZERO) { a, v -> a + v }
            val hasParts = listOf(
                "free quantity", "locked quantity", "pledged quantity",
                "earmarked quantity",
            ).any { it in headers }
            if (totalRaw != null && hasParts &&
                totalQty.subtract(partsSum).abs() > BigDecimal("0.001")
            ) {
                snapshotWarnings.getOrPut(snapKey) { mutableListOf() } +=
                    "Stated total quantity differs from " +
                    "free+locked+pledged+earmarked breakup; stated total " +
                    "kept - verify in review"
            }
            if (totalRaw == null && hasParts) {
                snapshotWarnings.getOrPut(snapKey) { mutableListOf() } +=
                    "Holdings quantity summed from " +
                    "free+locked+pledged+earmarked balances; verify in review"
            }
            rawSnapshots += DepTuple5(
                rowBo, isin, null, totalQty.abs(),
                mktVal?.let { it.abs() },
            )
        }
    }

    if (isoSkippedInternal > 0) {
        warnings += "Skipped $isoSkippedInternal internal pledge, earmark, " +
            "or pending sub-balance row(s) in CDSL UDiFF statement."
    }
    if (isoSkippedRejected > 0) {
        warnings += "Skipped $isoSkippedRejected rejected transaction " +
            "row(s) in CDSL UDiFF statement."
    }

    val isoKeys = isoSohRows.keys.sortedWith(
        compareBy({ it.first }, { it.second }, { it.third }),
    )
    for (key in isoKeys) {
        val (rowBo, isin, snapD) = key
        val entries = isoSohRows.getValue(key)
        val summaryVals = entries.filter { it.first == "S" }.map { it.second }
        val chosenQty: BigDecimal
        if (summaryVals.isNotEmpty()) {
            val unique = summaryVals.map { it.stripTrailingZeros() }.distinct()
            if (unique.size > 1) {
                warnings += "Skipped $isin on $snapD: conflicting CDSL " +
                    "UDiFF summary balances."
                skipped++
                continue
            }
            chosenQty = summaryVals[0]
            if (entries.any { it.first == "B" }) {
                snapshotWarnings.getOrPut(rowBo to isin) { mutableListOf() } +=
                    "Breakup balance rows ignored in favour of the summary " +
                    "balance (not double-counted)"
            }
        } else {
            if (key in isoSohTainted) {
                warnings += "Skipped $isin on $snapD: incomplete CDSL " +
                    "UDiFF breakup balances."
                skipped++
                continue
            }
            val breakup = entries.map { it.second }
            if (breakup.size !=
                breakup.map { it.stripTrailingZeros() }.distinct().size
            ) {
                snapshotWarnings.getOrPut(rowBo to isin) { mutableListOf() } +=
                    "Exact duplicate breakup balance row summed; verify it " +
                    "is not a page repeat double-counting a sub-balance"
            }
            chosenQty = breakup.fold(BigDecimal.ZERO) { a, v -> a + v }
        }
        registerBo(rowBo)
        ensureInstrument(isin, isin)
        if (rowBo !in covEndByBo || snapD > covEndByBo.getValue(rowBo)) {
            covEndByBo[rowBo] = snapD
        }
        rawSnapshots += DepTuple5(rowBo, isin, snapD, chosenQty, null)
    }

    if (boOrder.isEmpty() && !isoModeSeen) boOrder += curBoId

    val seenOccByAcc = mutableMapOf<String, MutableMap<String, Int>>()
    val transactions = mutableListOf<ParsedTransaction>()
    for (event in rawEvents) {
        val accKey = "demat:CDSL:${event.boId}"
        val detail = event.detail.toMutableMap()
        val narration = detail["narration"].orEmpty()
        val unclear = detail["narration_unclear"] == "true"
        detail.putAll(transferQuality(event.evType, narration, unclear))
        val dedupKey = listOf(
            event.evType.name, event.isin, event.date.toString(),
            event.qty.stripTrailingZeros().toPlainString(), "0",
            event.extRef.orEmpty(),
        ).joinToString("|")
        val occMap = seenOccByAcc.getOrPut(accKey) { mutableMapOf() }
        val occ = occMap[dedupKey] ?: 0
        occMap[dedupKey] = occ + 1
        detail["kind"] = inferDpc9Kind(
            event.isin, instrumentNames[event.isin] ?: event.isin,
        )
        detail["occurrence_index"] = occ.toString()
        holderByBo[event.boId]?.let { detail["holder_name"] = it }
        transactions += finishRow(
            ParsedTransaction(
                source = SourceKind.CDSL_CAS,
                sourceRow = event.lineNo,
                externalId = event.extRef,
                instrument = InstrumentRef(
                    isin = event.isin,
                    name = maskPansInText(
                        instrumentNames[event.isin] ?: event.isin,
                    ),
                ),
                type = event.evType,
                rawType = event.desc,
                tradeDate = event.date,
                quantity = event.qty,
                price = null,
                amount = null,
                currency = "INR",
                accountMasked = canonicalDepositoryMask(event.boId),
                panMasked = panByBo[event.boId]?.let(::maskPan),
                confidence = if (unclear || event.rowWarnings.isNotEmpty()) {
                    0.6
                } else {
                    0.85
                },
                warnings = event.rowWarnings + if (unclear) {
                    listOf(
                        "Narration does not say whether this was a market " +
                            "trade or an off-market transfer; classify in review",
                    )
                } else {
                    emptyList()
                },
                notes = narration.ifEmpty { null }
                    ?.let { "Narration: ${maskPansInText(it)}" },
                rawFields = sanitizeRawFields(detail),
            ),
        )
    }

    // Snapshot aggregation: sum per (BO, ISIN, date); value null if
    // any contributing row had no value (cdsl_dpc9.py:1188-1210).
    val snapAgg =
        linkedMapOf<Triple<String, String, LocalDate>, Pair<BigDecimal, BigDecimal?>>()
    for (snap in rawSnapshots) {
        val snapD = snap.c ?: covEndByBo[snap.a]
            ?: LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val key = Triple(snap.a, snap.b, snapD)
        val prev = snapAgg[key]
        snapAgg[key] = if (prev == null) {
            snap.d to snap.e
        } else {
            (prev.first + snap.d) to
                if (snap.e != null) {
                    (prev.second ?: BigDecimal.ZERO) + snap.e
                } else {
                    null
                }
        }
        // Duplicate snapshot rows sum (literal); name it when the same
        // key was already present from an earlier row.
        if (prev != null) {
            snapshotWarnings.getOrPut(key.first to key.second) { mutableListOf() } +=
                "Duplicate/corrected holdings snapshot for this " +
                "ISIN/account summed with the earlier row - verify in review"
        }
    }
    val holdings = snapAgg.entries
        .sortedWith(compareBy({ it.key.first }, { it.key.second }, { it.key.third }))
        .map { (key, qtyValue) ->
            val rowWarnings = snapshotWarnings[key.first to key.second].orEmpty().distinct()
            finishHolding(
                ParsedHolding(
                    source = SourceKind.CDSL_CAS,
                    instrument = InstrumentRef(
                        isin = key.second,
                        name = maskPansInText(
                            instrumentNames[key.second] ?: key.second,
                        ),
                    ),
                    quantity = qtyValue.first,
                    currentValue = qtyValue.second,
                    asOfDate = key.third,
                    accountMasked = canonicalDepositoryMask(key.first),
                    panMasked = panByBo[key.first]?.let(::maskPan),
                    confidence = if (rowWarnings.isEmpty()) 0.85 else 0.7,
                    warnings = rowWarnings,
                    rawFields = sanitizeRawFields(
                        buildMap {
                            put(
                                "kind",
                                inferDpc9Kind(
                                    key.second,
                                    instrumentNames[key.second] ?: key.second,
                                ),
                            )
                            holderByBo[key.first]?.let {
                                put("holder_name", it)
                            }
                        },
                    ),
                ),
            )
        }

    if (transactions.isNotEmpty()) {
        warnings += "CDSL depository statement transactions carry " +
            "quantities without execution prices. Use Zerodha tradebook " +
            "for exact stock cost basis; matching broker trades settle " +
            "automatically."
    }
    val pansSeen = boOrder.mapNotNull { panByBo[it] }.distinct()
    if (pansSeen.size > 1) {
        warnings += "File contains ${pansSeen.size} PANs " +
            "(${pansSeen.mapNotNull(::maskPan).joinToString()}); rows are " +
            "attributed per BO account - verify holder attribution in review"
    }
    if (transactions.isEmpty() && holdings.isEmpty()) {
        warnings += "No depository holdings/transaction rows recognised; " +
            "check this is a transaction-cum-holding statement"
    }
    return ParseResult(
        source = SourceKind.CDSL_CAS,
        transactions = transactions,
        holdings = holdings,
        panMasked = boOrder.firstNotNullOfOrNull { panByBo[it] }?.let(::maskPan),
        periodStart = covStartByBo.values.minOrNull(),
        periodEnd = boOrder.mapNotNull { covEndByBo[it] }.maxOrNull(),
        warnings = warnings.map(::maskPansInText).distinct(),
        skippedRows = skipped,
    )
}
