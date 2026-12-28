package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * CDSL Consolidated Account Statement parser — line-by-line transliteration.
 *
 * Chavanni has no native CDSL text parser: `cas_pdf.py` delegates to the
 * pinned `casparser` library
 * (`casparser @ git+https://github.com/codereverser/casparser.git@0c1300a…`,
 * Chavanni `pyproject.toml`) and converts its structured dict in
 * `_parse_demat_cas` (`src/chavanni/core/ingest/parsers/cas_pdf.py:277`).
 * So faithfulness here means two transliterations, in order:
 *
 *  1. casparser `casparser/parsers/cdsl.py` (pinned rev 0c1300a) — regexes,
 *     phase order (roster → scheme-meta → holdings walk), row shapes and
 *     fallbacks copied as-is, producing the same intermediate contract:
 *     accounts[] {name,type,dp_id,client_id,folios,balance,owners,
 *     equities[{isin,name,num_shares,price,value}],
 *     mutual_funds[{isin,name,balance,nav,value,total_cost,ucc,folio,pnl,
 *     return}], bonds[]} + statement_period + parse_warnings + nps.
 *  2. Chavanni `_parse_demat_cas` + helpers (`_merge_isin_rows`,
 *     `_real_total_cost`, `_opening_quality`, `_dec`) converting that
 *     contract to Homefolio's [ParseResult]: holdings only, no
 *     transactions (casparser switches holdings mode OFF at
 *     "statement of transactions"; Chavanni demat CAS = closing holdings
 *     as opening lots, unknown cost/date).
 *
 * Documented divergences (library/model, not logic):
 *  - casparser consumes positioned PDF atoms → Block/Cell
 *    (`pageobj.extract_atoms/blocks_from_atoms`, pypdfium2). PdfBox gives
 *    Homefolio extracted text lines only, so a "cell" here is a
 *    whitespace token and a "block" is a line (plus one wrapped
 *    continuation line for a holdings row with no data cells yet).
 *    Page numbers are unavailable, so casparser's page-2 roster scan and
 *    page>=3 holdings scan become whole-document scans gated by the same
 *    markers/modes. Multi-word names, which casparser keeps in one cell,
 *    are re-joined from tokens up to the first numeric/`--` token —
 *    exactly `_parse_holdings_row`'s data-boundary rule.
 *  - `_resolve_missing_mf_isin`'s final fallback
 *    `resolve_isin_by_amc_code` (casparser-isin DB) has no on-device
 *    equivalent; scheme-meta inference is kept, DB inference returns null
 *    and the row is left out with casparser's note, as in casparser when
 *    the DB also misses.
 *  - Chavanni `_ensure_mf_instrument` consults MFISINDb for amfi/type/ETF
 *    classification; Homefolio has no ISIN DB, so kind is left to the
 *    existing classifier and amfi/type are not set.
 *  - Chavanni stores amount=value when no real total cost is printed
 *    (flagged cost_known=false). Homefolio's model represents unknown
 *    cost as null averageCost, so that fallback becomes null instead of
 *    a fabricated cost; price still carries NAV/market price.
 *  - PANs are masked at parse time (Homefolio never stores raw PAN);
 *    Chavanni keeps detected_pan server-side.
 *  - casparser CDSL never populates bonds[] (SGB/bonds arrive as
 *    holdings-table rows); Chavanni's bond branch therefore has no CDSL
 *    input and is not reproduced. NSDL consolidated statements in the
 *    same casparser layout (roster + holding statement + MF units
 *    held) run through this parser with source NSDL_CAS and the
 *    _parse_demat_cas NSDL balance-shortfall rule; casparser's own
 *    nsdl.py is not in the Chavanni tree, so NSDL-specific cell
 *    templates beyond the shared layout remain unverified and the
 *    legacy reader stays as zero-holdings fallback.
 */
object CdslCasParser {

    // --- patterns: casparser/parsers/cdsl.py, verbatim ---
    private val ISIN_RE = Regex("""^[A-Z]{2}[0-9A-Z]{9}\d$""")
    private val INF_ISIN_RE = Regex("""^INF[0-9A-Z]{8}\d$""")
    private val NUMERIC_RE = Regex("""^-?(?:[\d,]+(?:\.\d+)?|\.\d+)$""")
    private val FOLIO_TAIL_RE = Regex("""\d+/\d+""")
    private val MF_FOLIO_RE = Regex("""^\d{4,}(?:/\d+)?$""")
    private val PARTIAL_ISIN_RE = Regex("""^IN[EF9][0-9A-Z￾­\n]{3,}""")
    private val PERIOD_RE = Regex(
        """(?:for\s+the\s+period\s+from|statement\s+for\s+the\s+period\s+from)\s+""" +
            """(\d{2}[-/][A-Za-z0-9]{2,3}[-/]\d{4})\s+to\s+(\d{2}[-/][A-Za-z0-9]{2,3}[-/]\d{4})""",
        RegexOption.IGNORE_CASE,
    )
    private val DEMAT_TYPE_RE = Regex("""^(CDSL|NSDL)\s+Demat\s+Account\s*$""", RegexOption.IGNORE_CASE)
    private val PAN_RE = Regex("""(.+?)\s*\(\s*PAN\s*:\s*([^)]+?)\s*\)""", RegexOption.IGNORE_CASE)
    private val SUMMARY_DPC_RE = Regex(
        """DP\s*Id\s*:\s*(\S+?)\s+Client\s*Id\s*:\s*(\d+)""",
        RegexOption.IGNORE_CASE,
    )
    private val SECTION_DPC_RE = Regex(
        """DP\s*Name\s*:\s*(.+?)\s+DP\s*ID\s*:\s*(\S+)\s+CLIENT\s*ID\s*:\s*(\S+)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    // casparser SECTION_BOID_RE, including the repeated-label variant (#162).
    // Kotlin has no (?-i:...) scoped flag; the non-ASCII branch is
    // case-insensitive-safe because it matches no ASCII letters.
    private val SECTION_BOID_RE = Regex(
        """DP\s*Name\s*:\s*(.+?)\s+(?:BO\s*ID|DPID)\s*:\s*""" +
            """(?:(?:BO\s*ID|DPID|(?:(?:BO|DPID)\s*)?""" +
            """[^\x00-\x7F\s]+(?:\s+[^\x00-\x7F\s]+)*)\s*:\s*)*""" +
            """([A-Z0-9]{16})""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val NPS_SCHEME_MARKER = "nps trust"

    /** casparser detect.py: CDSL iff the header names the depository. */
    fun looksLikeCdslCas(text: String): Boolean {
        val head = text.lines().take(120).joinToString("\n")
        return "Central Depository Services (India) Limited" in head ||
            ("HOLDING STATEMENT AS ON" in text.uppercase() &&
                "MUTUAL FUND UNITS HELD AS ON" in text.uppercase())
    }

    /**
     * NSDL consolidated CAS in the casparser layout: issuer header
     * plus the holdings/MF-units section markers (or an NSDL summary
     * roster row). Plain NSDL transaction statements keep the legacy
     * reader, which imports their transaction rows.
     */
    fun looksLikeNsdlCas(text: String): Boolean {
        val head = text.lines().take(120).joinToString("\n")
        val upper = text.uppercase()
        val issuer = "National Securities Depository" in head ||
            "NSDL" in head.uppercase()
        if (!issuer) return false
        return ("HOLDING STATEMENT" in upper && "AS ON" in upper &&
            "MUTUAL FUND UNITS HELD AS ON" in upper) ||
            Regex(
                "(?im)^NSDL\\s+Demat\\s+Account\\b.*DP\\s*Id\\s*:",
            ).containsMatchIn(text)
    }

    // --- decimal helpers: cdsl.py _to_decimal/_opt_decimal/_looks_numeric ---
    private fun toDecimal(text: String?): BigDecimal {
        if (text == null) return BigDecimal.ZERO
        val s = text.replace(",", "").trim()
        if (s.isEmpty() || s in setOf("-", "--", "N.A", "NA")) return BigDecimal.ZERO
        return s.toBigDecimalOrNull() ?: BigDecimal.ZERO
    }

    private fun optDecimal(text: String?): BigDecimal? {
        if (text == null) return null
        val s = text.replace(",", "").trim()
        if (s.isEmpty() || s in setOf("-", "--", "N.A", "NA")) return null
        return s.toBigDecimalOrNull()
    }

    private fun looksNumeric(text: String): Boolean {
        val s = text.trim()
        return s.isNotEmpty() && NUMERIC_RE.matches(s)
    }

    private fun relClose(a: BigDecimal, b: BigDecimal): Boolean {
        // cdsl.py _rel_close, rel=0.005
        if (b.signum() == 0) return a.abs() <= BigDecimal("0.01")
        return a.subtract(b).abs().divide(b.abs(), 10, RoundingMode.HALF_UP) <=
            BigDecimal("0.005")
    }

    /** cdsl.py _resolve_cdsl_mf_pnl_returns, line for line. */
    private fun resolveCdslMfPnlReturns(
        numerics: List<String>,
        value: BigDecimal,
        invested: BigDecimal?,
        hasDistribCol: Boolean,
    ): Pair<BigDecimal?, BigDecimal?> {
        if (!hasDistribCol) return null to null
        val valueIdx = if (numerics.size >= 4) 3 else 2
        val remaining = numerics.drop(valueIdx + 1).map(::toDecimal)
            .filter { it.signum() != 0 }
        val expectedPnl =
            if (invested != null && invested.signum() > 0) value - invested else null
        var pnl: BigDecimal? = null
        var ret: BigDecimal? = null
        if (expectedPnl != null) {
            for (r in remaining) {
                if (relClose(r, expectedPnl)) { pnl = r; break }
            }
            if (pnl == null && numerics.size >= 6) {
                val posPnl = optDecimal(numerics[numerics.size - 2])
                if (posPnl != null && relClose(posPnl, expectedPnl)) pnl = posPnl
            }
        }
        val others = remaining.filter { it != pnl }
        when {
            pnl != null && others.isNotEmpty() -> ret = others.last()
            pnl == null && expectedPnl != null -> {
                for (r in others) {
                    if (r.abs() < BigDecimal("100")) { ret = r; break }
                }
            }
            numerics.size >= 5 -> ret = optDecimal(numerics.last())
        }
        if (pnl?.signum() == 0) pnl = null
        if (ret?.signum() == 0) ret = null
        return pnl to ret
    }

    // --- intermediate contract: casparser.types NSDLCASData shapes ---
    private data class EquityRow(
        val isin: String, val name: String?,
        val numShares: BigDecimal, val price: BigDecimal, val value: BigDecimal,
        val sourceRow: Int,
    )

    private data class MfRow(
        val isin: String, val name: String?,
        val balance: BigDecimal, val nav: BigDecimal, val value: BigDecimal,
        val totalCost: BigDecimal? = null, val avgCost: BigDecimal? = null,
        val ucc: String? = null, val folio: String? = null,
        val pnl: BigDecimal? = null, val returnPct: BigDecimal? = null,
        val sourceRow: Int,
    )

    private class DematAccount(
        val name: String, val type: String,
        val dpId: String, val clientId: String,
        val folios: Int, val balance: BigDecimal,
        val ownersPanMasked: List<String>,
    ) {
        val equities = mutableListOf<EquityRow>()
        val mutualFunds = mutableListOf<MfRow>()
    }

    private fun fullType(typeWord: String) = "${typeWord.uppercase()} Demat Account"
    private fun accountKey(typeWord: String, dpId: String, clientId: String) =
        Triple(typeWord.uppercase(), dpId.trim(), clientId.trim())

    /** cdsl.py _split_bo_id. */
    private fun splitBoId(boId: String): Triple<String, String, String> {
        if (boId.length != 16) return Triple("", "", "")
        if (boId.substring(0, 2).uppercase() == "IN") {
            return Triple("NSDL", boId.substring(0, 8), boId.substring(8))
        }
        if (boId.all { it.isDigit() }) {
            return Triple("CDSL", boId.substring(0, 8), boId.substring(8))
        }
        return Triple("", "", "")
    }

    private fun tokens(line: String): List<String> =
        line.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }

    fun parse(
        rawText: String,
        sourceKind: SourceKind = SourceKind.CDSL_CAS,
    ): ParseResult {
        // Positioned extraction primary: tab cells keep blank
        // columns as explicit nil tokens (see DepositoryParity.kt).
        val text = positionedCellsToLines(normalizeCasText(rawText))
        val lines = text.lines()

        // _find_period
        var periodStart: LocalDate? = null
        var periodEnd: LocalDate? = null
        for (line in lines) {
            val m = PERIOD_RE.find(line) ?: continue
            periodStart = parseCasDate(m.groupValues[1], null)
            periodEnd = parseCasDate(m.groupValues[2], null)
            break
        }
        if (periodEnd == null) {
            // Homefolio fallback (legacy parsePeriod) so holdings get an
            // as-of date; casparser would leave period empty and Chavanni
            // substitutes today_ist().
            val (s, e) = parsePeriodFallback(text)
            if (periodStart == null) periodStart = s
            periodEnd = e
        }

        // Phase 1: account roster (casparser: page 2; here whole document,
        // same recognisers). Owners accumulate until a summary row.
        val accountsByKey = linkedMapOf<Triple<String, String, String>, DematAccount>()
        val orderedAccounts = mutableListOf<DematAccount>()
        var mfFoliosAccount: DematAccount? = null
        var pendingOwners = mutableListOf<String>() // masked PANs only

        for (line in lines) {
            val txt = line.trim()
            if (txt.isEmpty()) continue
            val ltxt = txt.lowercase()
            if ("in the single name of" in ltxt || "in the joint name" in ltxt) {
                pendingOwners = mutableListOf()
                continue
            }
            if (PAN_RE.containsMatchIn(txt) && "Mutual" !in txt) {
                for (m in PAN_RE.findAll(txt)) {
                    findMaskedPan(m.groupValues[2])?.let { pendingOwners += it }
                }
                continue
            }
            summaryDematRow(txt, pendingOwners)?.let { (ac, key) ->
                if (key !in accountsByKey) {
                    accountsByKey[key] = ac
                    orderedAccounts += ac
                }
                // Owners belong to the account they precede; the next
                // account must not inherit them.
                pendingOwners = mutableListOf()
                return@let
            }
            if (mfFoliosAccount == null) {
                summaryMfFoliosRow(txt, pendingOwners)?.let {
                    mfFoliosAccount = it
                    orderedAccounts += it
                    pendingOwners = mutableListOf()
                }
            }
        }

        // Phase 2: scheme-code -> descriptive entries (cdsl.py phase 2).
        // Bound-scan until the first per-account BO ID section header.
        val schemeMeta = linkedMapOf<String, MutableList<MutableMap<String, String>>>()
        var pendingScheme = mutableMapOf<String, String>()
        for (line in lines) {
            val txt = line.trim()
            if (SECTION_BOID_RE.containsMatchIn(txt)) break
            when {
                "Scheme Name :" in txt && "Scheme Code :" in txt -> {
                    val sm = Regex(
                        """Scheme\s*Name\s*:\s*(.+?)\s+Scheme\s*Code\s*:\s*(\S+)""",
                        RegexOption.DOT_MATCHES_ALL,
                    ).find(txt)
                    if (sm != null) {
                        pendingScheme = mutableMapOf(
                            "scheme_name" to sm.groupValues[1].replace("\n", " ").trim(),
                            "scheme_code" to sm.groupValues[2].trim(),
                        )
                    }
                }
                "Folio No :" in txt -> {
                    Regex("""Folio\s*No\s*:\s*(\S+)""").find(txt)?.let {
                        pendingScheme["folio"] = it.groupValues[1]
                    }
                }
                "ISIN :" in txt && "UCC" in txt -> {
                    val im = Regex("""ISIN\s*:\s*(\S+)""").find(txt)
                    val um = Regex("""UCC\s*:\s*([\w/]+)?""").find(txt)
                    if (im != null && pendingScheme["scheme_code"] != null) {
                        pendingScheme["isin"] = im.groupValues[1]
                        um?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() }
                            ?.let { pendingScheme["ucc"] = it }
                        schemeMeta.getOrPut(pendingScheme.getValue("scheme_code")) {
                            mutableListOf()
                        } += pendingScheme.toMutableMap()
                        pendingScheme = mutableMapOf()
                    }
                }
            }
        }

        val inferredIsinNotes = mutableListOf<String>()

        // Phase 3: walk for holdings tables (cdsl.py phase 3, same order).
        var curAccount: DematAccount? = null
        var curMode: String? = null // "equities" | "mf_holdings"
        var index = 0
        while (index < lines.size) {
            val lineNumber = index + 1
            var txt = lines[index].trim()
            index++
            if (txt.isEmpty() || txt == "") continue
            val ltxt = txt.lowercase()

            SECTION_BOID_RE.find(txt)?.let { m ->
                val (typeWord, dpId, clientId) = splitBoId(m.groupValues[2])
                if (typeWord.isNotEmpty()) {
                    curAccount = accountsByKey[accountKey(typeWord, dpId, clientId)]
                    // Divergence: roster scan may miss an account whose
                    // summary row wrapped; create it so holdings are not
                    // dropped (casparser drops them: cur_account None).
                    if (curAccount == null) {
                        val ac = DematAccount(
                            name = m.groupValues[1].trim(),
                            type = fullType(typeWord),
                            dpId = dpId, clientId = clientId,
                            folios = 0, balance = BigDecimal.ZERO,
                            ownersPanMasked = pendingOwners.toList(),
                        )
                        accountsByKey[accountKey(typeWord, dpId, clientId)] = ac
                        orderedAccounts += ac
                        curAccount = ac
                    }
                    curMode = null
                }
                return@let
            }
            if (SECTION_BOID_RE.containsMatchIn(txt)) continue

            SECTION_DPC_RE.find(txt)?.let { m ->
                var typeWord = "CDSL"
                if ("NSDL" in txt.uppercase() && "CDSL" !in txt.uppercase()) {
                    typeWord = "NSDL"
                }
                val key = accountKey(typeWord, m.groupValues[2], m.groupValues[3])
                curAccount = accountsByKey[key]
                if (curAccount == null) {
                    val ac = DematAccount(
                        name = m.groupValues[1].trim(),
                        type = fullType(typeWord),
                        dpId = m.groupValues[2].trim(),
                        clientId = m.groupValues[3].trim(),
                        folios = 0, balance = BigDecimal.ZERO,
                        ownersPanMasked = pendingOwners.toList(),
                    )
                    accountsByKey[key] = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = null
            }
            if (SECTION_DPC_RE.containsMatchIn(txt)) continue

            if ("statement of transactions" in ltxt ||
                "transaction statement" in ltxt
            ) {
                // casparser switches holdings mode OFF at the
                // transaction section (Chavanni demat CAS is
                // holdings only, cas_pdf.py:277 _parse_demat_cas);
                // NSDL prints the heading as "Transaction
                // Statement", CDSL as "Statement of Transactions".
                curMode = null
                continue
            }
            if ("holding statement" in ltxt && "as on" in ltxt) {
                if (curAccount == null) {
                    // No per-account DP Name/BO ID section header
                    // preceded the table (NSDL consolidated layout
                    // goes roster -> HOLDING STATEMENT): attribute
                    // to the sole roster demat account. With several
                    // roster accounts the table stays unattributed
                    // rather than guessing an owner.
                    val dematAccounts = orderedAccounts.filter {
                        it.dpId.isNotEmpty() || it.clientId.isNotEmpty()
                    }
                    if (dematAccounts.size == 1) {
                        curAccount = dematAccounts[0]
                    }
                }
                curMode = "equities"
                continue
            }
            if ("mutual fund units held as on" in ltxt) {
                curAccount = mfFoliosAccount
                if (curAccount == null) {
                    // Same roster-miss divergence as above.
                    val ac = DematAccount(
                        name = "Mutual Fund Folios", type = "Mutual Fund Folios",
                        dpId = "", clientId = "", folios = 0,
                        balance = BigDecimal.ZERO,
                        ownersPanMasked = pendingOwners.toList(),
                    )
                    mfFoliosAccount = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = "mf_holdings"
                continue
            }
            if (isHoldingsHeader(txt) || isTotalRow(txt)) continue
            val account = curAccount ?: continue
            val mode = curMode ?: continue

            // Wrapped row: ISIN/name line with too few data tokens, data
            // on the next line (block-cell divergence, see header doc).
            if (index < lines.size) {
                val toks = tokens(txt)
                val numericCount = toks.count { looksNumeric(it) || it in setOf("--", "-") }
                val next = lines[index].trim()
                if (numericCount < 3 && next.isNotEmpty() &&
                    !ISIN_RE.matches(tokens(next).firstOrNull().orEmpty()) &&
                    "holding statement" !in next.lowercase() &&
                    "statement of transactions" !in next.lowercase() &&
                    "mutual fund units held" !in next.lowercase() &&
                    tokens(next).any { looksNumeric(it) }
                ) {
                    txt = "$txt $next"
                    index++
                }
            }

            if (mode == "equities") {
                val row = parseHoldingsRow(txt, lineNumber) ?: continue
                if (INF_ISIN_RE.matches(row.isin)) {
                    // ETFs in the demat table route to mutual_funds.
                    account.mutualFunds += MfRow(
                        isin = row.isin, name = row.name,
                        balance = row.numShares, nav = row.price,
                        value = row.value, sourceRow = lineNumber,
                    )
                } else {
                    account.equities += row
                }
            } else {
                parseMfHoldingsRow(txt, schemeMeta, inferredIsinNotes, lineNumber)
                    ?.let { account.mutualFunds += it }
            }
        }

        // casparser parse_warnings: balance reconciliation per account.
        val parseWarnings = inferredIsinNotes.toMutableList()
        for (ac in orderedAccounts) {
            if (ac.balance.signum() == 0) continue // roster-miss accounts
            val holdingsSum = ac.equities.fold(BigDecimal.ZERO) { a, e -> a + e.value } +
                ac.mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + m.value }
            if (holdingsSum.subtract(ac.balance).abs() > BigDecimal("0.01")) {
                parseWarnings += "${ac.type} (${ac.name}): parsed holdings value " +
                    "$holdingsSum does not match statement balance ${ac.balance}"
            }
        }

        val npsSchemeCount = lines.count {
            it.trim().lowercase().startsWith(NPS_SCHEME_MARKER)
        }

        return convertDematCas(
            sourceKind = sourceKind,
            accounts = orderedAccounts,
            periodStart = periodStart,
            periodEnd = periodEnd,
            parseWarnings = parseWarnings,
            npsSchemeCount = npsSchemeCount,
            firstPanMasked = firstHolderPanMasked(text),
        )
    }

    // --- summary-row recognisers (cdsl.py page-2, line-cell form) ---

    private fun summaryDematRow(
        txt: String,
        owners: List<String>,
    ): Pair<DematAccount, Triple<String, String, String>>? {
        // _is_summary_demat_row + _account_from_summary_row: type cell,
        // broker + "DP Id:.. Client Id:.." , folios, value (last two
        // numerics on the line).
        val typeMatch = Regex(
            """^(CDSL|NSDL)\s+Demat\s+Account\b(.*)$""",
            RegexOption.IGNORE_CASE,
        ).find(txt) ?: return null
        val dpc = SUMMARY_DPC_RE.find(txt) ?: return null
        val typeWord = typeMatch.groupValues[1].uppercase()
        val numerics = tokens(txt).filter { looksNumeric(it) }
        val balance = numerics.lastOrNull()?.let(::toDecimal) ?: BigDecimal.ZERO
        val folios = numerics.getOrNull(numerics.size - 2)
            ?.let { toDecimal(it).toInt() } ?: 0
        val broker = SUMMARY_DPC_RE.replace(typeMatch.groupValues[2], "")
            .replace(Regex("""\s+"""), " ").trim()
            .removeSuffix(folios.toString()).trim()
        val ac = DematAccount(
            name = broker,
            type = fullType(typeWord),
            dpId = dpc.groupValues[1],
            clientId = dpc.groupValues[2],
            folios = folios,
            balance = balance,
            ownersPanMasked = owners.toList(),
        )
        return ac to accountKey(typeWord, ac.dpId, ac.clientId)
    }

    private fun summaryMfFoliosRow(
        txt: String,
        owners: List<String>,
    ): DematAccount? {
        // _is_summary_mf_folios_row + _mf_folios_account_from_summary
        if (!Regex("""^Mutual\s+Fund\s+Folios""", RegexOption.IGNORE_CASE)
                .containsMatchIn(txt)
        ) return null
        if (SUMMARY_DPC_RE.containsMatchIn(txt)) return null
        val numerics = tokens(txt).filter { looksNumeric(it) }
        if (numerics.isEmpty()) return null
        return DematAccount(
            name = "Mutual Fund Folios",
            type = "Mutual Fund Folios",
            dpId = "", clientId = "",
            folios = numerics.firstOrNull()?.let { toDecimal(it).toInt() } ?: 0,
            balance = numerics.last().let(::toDecimal),
            ownersPanMasked = owners.toList(),
        )
    }

    // --- helpers: cdsl.py _is_holdings_header/_is_total_row ---
    private fun isHoldingsHeader(txt: String): Boolean {
        if (Regex("""\b(IN[EF9][0-9A-Z]{8}\d)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(txt)
        ) return false
        val ltxt = txt.lowercase().replace("\n", " ").replace("\t\t", " ")
        if ("isin" in ltxt && ("security" in ltxt || "scheme name" in ltxt)) return true
        if ("current" in ltxt && "bal" in ltxt && "market" in ltxt) return true
        return false
    }

    private fun isTotalRow(txt: String): Boolean =
        tokens(txt).firstOrNull()?.lowercase() in
            setOf("sub", "total", "grand") &&
            txt.trim().lowercase().let {
                it.startsWith("sub total") || it.startsWith("total") ||
                    it.startsWith("grand total")
            }

    /** cdsl.py _parse_holdings_row: ISIN | Security | Current Bal | … |
     *  Market Price | Value. num_shares = first data cell, price =
     *  second-last, value = last. Position-based, not reconciliation. */
    private fun parseHoldingsRow(txt: String, lineNumber: Int): EquityRow? {
        val cells = tokens(txt)
        if (cells.isEmpty()) return null
        val first = cells[0].trim()
        if (!ISIN_RE.matches(first)) return null
        var dataStart: Int? = null
        for (i in 1 until cells.size) {
            val t = cells[i].trim()
            if (looksNumeric(t) || t in setOf("--", "-")) {
                dataStart = i
                break
            }
        }
        val start = dataStart ?: return null
        if (cells.size - start < 3) return null
        val name = cells.subList(1, start)
            .filter { it.isNotBlank() && it.trim() != "@" }
            .joinToString(" ").ifEmpty { null }
        return EquityRow(
            isin = first,
            name = name,
            numShares = toDecimal(cells[start]),
            price = toDecimal(cells[cells.size - 2]),
            value = toDecimal(cells[cells.size - 1]),
            sourceRow = lineNumber,
        )
    }

    // --- MF row helpers: cdsl.py, line for line ---
    private fun splitSchemeCode(name: String): Pair<String?, String> {
        Regex("""^\s*([A-Z0-9]+(?:-[A-Z0-9]+)*)\s+-\s+(.+)$""").find(name)?.let {
            return it.groupValues[1] to it.groupValues[2].trim()
        }
        Regex("""^\s*([A-Z0-9]+)\s*-\s*(.+)$""").find(name)?.let {
            return it.groupValues[1] to it.groupValues[2].trim()
        }
        return null to name.trim()
    }

    private fun findMfFolioWithoutIsin(
        cells: List<String>,
        schemeMeta: Map<String, List<Map<String, String>>>,
    ): Int? {
        val knownFolios = schemeMeta.values.flatten()
            .mapNotNull { it["folio"] }.toSet()
        // Name is multi-token in line form; folio is the first token
        // after the name that matches, bounded like casparser's cells
        // 1..2 by requiring it before any numeric data run.
        for (i in 1 until minOf(cells.size, 12)) {
            val s = cells[i].trim()
            if (looksNumeric(s) && !MF_FOLIO_RE.matches(s)) return null
            if (MF_FOLIO_RE.matches(s) || s in knownFolios) {
                val prev = cells[i - 1].trim()
                if (PARTIAL_ISIN_RE.containsMatchIn(prev)) return null
                return i
            }
        }
        return null
    }

    private fun normaliseSchemeName(name: String): String =
        Regex("""[a-z0-9]+""").findAll(name.lowercase())
            .map { it.value }.sorted().joinToString(" ")

    private fun folioAgrees(meta: Map<String, String>, folio: String?): Boolean =
        !(folio != null && meta["folio"] != null) || meta["folio"] == folio

    private fun metaForMissingIsin(
        entries: List<Map<String, String>>,
        schemeName: String,
        folio: String?,
    ): Map<String, String>? {
        val wanted = normaliseSchemeName(schemeName)
        val matches = entries.filter { m ->
            ISIN_RE.matches(m["isin"].orEmpty()) &&
                folioAgrees(m, folio) &&
                normaliseSchemeName(m["scheme_name"].orEmpty()) == wanted
        }
        return if (matches.size == 1) matches[0] else null
    }

    private fun resolveMissingMfIsin(
        name: String?,
        folio: String?,
        schemeMeta: Map<String, List<Map<String, String>>>,
    ): String? {
        if (name.isNullOrEmpty()) return null
        val (code, schemeName) = splitSchemeCode(name)
        if (code == null || schemeName.isEmpty()) return null
        metaForMissingIsin(schemeMeta[code].orEmpty(), schemeName, folio)
            ?.let { return it["isin"] }
        // casparser: resolve_isin_by_amc_code (ISIN DB) — no on-device DB.
        return null
    }

    private fun uccForRow(
        entries: List<Map<String, String>>,
        isin: String,
        folio: String?,
        schemeName: String,
    ): String? {
        val same = entries.filter { it["isin"] == isin && folioAgrees(it, folio) }
        if (same.size == 1) return same[0]["ucc"]
        if (entries.size == 1 && !ISIN_RE.matches(entries[0]["isin"].orEmpty())) {
            val meta = entries[0]
            val metaName = meta["scheme_name"].orEmpty()
            if (folioAgrees(meta, folio) &&
                (metaName.isEmpty() ||
                    normaliseSchemeName(metaName) == normaliseSchemeName(schemeName))
            ) {
                return meta["ucc"]
            }
        }
        return null
    }

    /** cdsl.py _parse_mf_holdings_row (13/7/7-cell templates; token form). */
    private fun parseMfHoldingsRow(
        txt: String,
        schemeMeta: Map<String, List<Map<String, String>>>,
        notes: MutableList<String>,
        lineNumber: Int,
    ): MfRow? {
        val cells = tokens(txt)
        if (cells.size < 5) return null
        var isinIdx: Int? = null
        var isin: String? = null
        for (i in cells.indices) {
            if (ISIN_RE.matches(cells[i].trim())) {
                isinIdx = i; isin = cells[i].trim(); break
            }
            // ISIN follows the name; stop scanning once data numerics
            // start (a numeric token cannot be part of the name cell in
            // casparser's block form beyond the scheme-code prefix).
            if (i > 0 && looksNumeric(cells[i])) break
        }
        val nameEnd: Int
        var folioIdx: Int
        if (isinIdx != null) {
            nameEnd = isinIdx
            folioIdx = isinIdx + 1
        } else {
            val foundFolio = findMfFolioWithoutIsin(cells, schemeMeta)
                ?: return null
            folioIdx = foundFolio
            nameEnd = folioIdx
        }
        if (folioIdx >= cells.size) return null
        val name = cells.subList(0, nameEnd)
            .filter { it.isNotBlank() }.joinToString(" ").ifEmpty { null }
        var folio: String? = cells[folioIdx].trim().ifEmpty { null }
        var folioEnd = folioIdx
        if (folio != null && folioIdx + 1 < cells.size) {
            val tail = cells[folioIdx + 1].trim()
            if (FOLIO_TAIL_RE.matches(tail)) {
                folio += tail
                folioEnd = folioIdx + 1
            }
        }
        val discIdx = folioEnd + 1
        val hasDistribCol = discIdx < cells.size && !looksNumeric(cells[discIdx])
        val dataStart = discIdx + if (hasDistribCol) 1 else 0
        // Dash/NA placeholders are cells too: dropping them shifts
        // invested/value/pnl one column left (casparser keeps cells).
        val numerics = cells.drop(dataStart).filter {
            looksNumeric(it) || it in setOf("-", "--", "NA", "N.A")
        }
        if (numerics.size < 3) return null

        if (isin == null) {
            isin = resolveMissingMfIsin(name, folio, schemeMeta)
            val (code, _) = splitSchemeCode(name.orEmpty())
            if (isin == null) {
                if (code != null) {
                    notes += "CDSL MF holding with scheme code $code printed " +
                        "no ISIN and could not be identified; left out"
                }
                return null
            }
            notes += "CDSL MF holding with scheme code $code printed no " +
                "ISIN; inferred $isin from the scheme code and name"
        }

        val balance = toDecimal(numerics[0])
        val nav = toDecimal(numerics[1])
        val invested: BigDecimal?
        val value: BigDecimal
        if (numerics.size >= 4) {
            invested = optDecimal(numerics[2])
            value = toDecimal(numerics[3])
        } else {
            invested = null
            value = toDecimal(numerics[2])
        }
        val (pnl, ret) = resolveCdslMfPnlReturns(numerics, value, invested, hasDistribCol)
        var ucc: String? = null
        if (name != null) {
            val (code, schemeName) = splitSchemeCode(name)
            if (code != null) {
                ucc = uccForRow(schemeMeta[code].orEmpty(), isin, folio, schemeName)
            }
        }
        return MfRow(
            isin = isin, name = name, balance = balance, nav = nav,
            value = value, totalCost = invested, ucc = ucc, folio = folio,
            pnl = pnl, returnPct = ret, sourceRow = lineNumber,
        )
    }

    // --- Chavanni cas_pdf.py conversion helpers ---
    /** _real_total_cost: zero means none. */
    private fun realTotalCost(raw: BigDecimal?): BigDecimal? {
        if (raw == null) return null
        val cost = raw.abs()
        return if (cost.signum() > 0) cost else null
    }

    /** _merge_isin_rows for equities (qty/value/price). */
    private fun mergeEquityRows(
        rows: List<EquityRow>,
        warnings: MutableList<String>,
    ): List<EquityRow> {
        val merged = mutableListOf<EquityRow>()
        val pos = mutableMapOf<String, Int>()
        for (row in rows) {
            val isin = row.isin.trim().uppercase()
            if (isin.isEmpty()) { merged += row; continue }
            val at = pos[isin]
            if (at == null) {
                pos[isin] = merged.size
                merged += row
                continue
            }
            val prev = merged[at]
            // Exact repeat print (summary/detailed or page repeat):
            // keep one copy instead of summing a double-count.
            // Split rows with different qty/value still merge below
            // (cas_pdf.py:85 _merge_isin_rows).
            if (prev.numShares.compareTo(row.numShares) == 0 &&
                prev.value.compareTo(row.value) == 0
            ) {
                // Named superset: Chavanni _merge_isin_rows sums
                // (cas_pdf.py:85-123); Homefolio keeps one exact
                // repeat, but never silently.
                warnings += "Exact duplicate holding row for $isin " +
                    "(${row.numShares} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = prev.numShares + row.numShares
            val v = prev.value.abs() + row.value.abs()
            merged[at] = prev.copy(
                numShares = q, value = v,
                price = if (q.signum() > 0 && v.signum() > 0) {
                    v.divide(q, 10, RoundingMode.HALF_UP)
                } else prev.price,
            )
        }
        return merged
    }

    /** _merge_isin_rows for mutual funds (qty/value/nav/total_cost). */
    private fun mergeMfRows(
        rows: List<MfRow>,
        warnings: MutableList<String>,
    ): List<MfRow> {
        val merged = mutableListOf<MfRow>()
        val pos = mutableMapOf<String, Int>()
        for (row in rows) {
            val isin = row.isin.trim().uppercase()
            if (isin.isEmpty()) { merged += row; continue }
            val at = pos[isin]
            if (at == null) {
                pos[isin] = merged.size
                merged += row
                continue
            }
            val prev = merged[at]
            if (prev.balance.compareTo(row.balance) == 0 &&
                prev.value.compareTo(row.value) == 0 &&
                prev.folio == row.folio
            ) {
                warnings += "Exact duplicate holding row for $isin " +
                    "(${row.balance} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = prev.balance + row.balance
            val v = prev.value.abs() + row.value.abs()
            val cPrev = realTotalCost(prev.totalCost)
            val cNew = realTotalCost(row.totalCost)
            merged[at] = prev.copy(
                balance = q, value = v,
                nav = if (q.signum() > 0 && v.signum() > 0) {
                    v.divide(q, 10, RoundingMode.HALF_UP)
                } else prev.nav,
                totalCost = if (cPrev != null && cNew != null) cPrev + cNew else null,
            )
        }
        return merged
    }

    /**
     * Chavanni `_parse_demat_cas` (cas_pdf.py:277) → ParseResult.
     * Same order: merge, MF-folios pseudo-account first-class, balance
     * warnings, equities, demat MFs, NPS warning, opening-balance warning.
     */
    private fun convertDematCas(
        sourceKind: SourceKind,
        accounts: List<DematAccount>,
        periodStart: LocalDate?,
        periodEnd: LocalDate?,
        parseWarnings: List<String>,
        npsSchemeCount: Int,
        firstPanMasked: String?,
    ): ParseResult {
        val warnings = parseWarnings.toMutableList()
        var noIsinRows = 0
        var zeroQtyRows = 0
        val holdings = mutableListOf<ParsedHolding>()
        var anyOpening = false

        for (acc in accounts) {
            val equities = mergeEquityRows(acc.equities, warnings)
            val mutualFunds = mergeMfRows(acc.mutualFunds, warnings)
            val accType = acc.type.uppercase()
            val isMfFoliosPseudo =
                "MUTUAL FUND FOLIO" in accType ||
                    "MUTUAL FUND FOLIO" in acc.name.uppercase() ||
                    (acc.dpId.isEmpty() && acc.clientId.isEmpty() &&
                        equities.isEmpty() && mutualFunds.isNotEmpty())
            val panMasked = acc.ownersPanMasked.firstOrNull() ?: firstPanMasked

            if (isMfFoliosPseudo) {
                for (mf in mutualFunds) {
                    if (mf.isin.isBlank()) { noIsinRows++; continue }
                    val folioExt = mf.folio?.takeIf { it.isNotBlank() } ?: "SOA-MF"
                    val qty = mf.balance.abs()
                    if (qty.signum() <= 0) { zeroQtyRows++; continue } // _append_opening_holding
                    val nav = mf.nav.abs()
                    val value = mf.value.abs()
                    val costGiven = realTotalCost(mf.totalCost)
                    anyOpening = true
                    holdings += ParsedHolding(
                        source = sourceKind,
                        sourceRow = mf.sourceRow,
                        instrument = InstrumentRef(
                            isin = mf.isin.uppercase(),
                            name = mf.name ?: mf.isin,
                            folioMasked = maskAccountRef(folioExt),
                        ),
                        quantity = qty,
                        // _opening_quality(cost_known = cost_given != null);
                        // unknown cost stays null, never value-as-cost.
                        averageCost = when {
                            mf.avgCost != null -> mf.avgCost.abs()
                            costGiven != null ->
                                costGiven.divide(qty, 10, RoundingMode.HALF_UP)
                            else -> null
                        },
                        price = nav.takeIf { it.signum() > 0 },
                        currentValue = value.takeIf { it.signum() > 0 },
                        asOfDate = periodEnd,
                        accountMasked = maskAccountRef(folioExt),
                        panMasked = panMasked,
                        confidence = 0.9,
                        rawFields = sanitizeRawFields(
                            buildMap {
                                put("soa_mf_from_demat_cas", "true")
                                put("openingLot", "true")
                                put("holdingKind", "closing")
                                put(
                                    "costKnown",
                                    (costGiven != null).toString(),
                                )
                                put("acquiredKnown", "false")
                                mf.ucc?.let { put("ucc", it) }
                                mf.pnl?.let { put("pnl", it.toPlainString()) }
                                mf.returnPct?.let {
                                    put("return_pct", it.toPlainString())
                                }
                            },
                        ),
                    )
                }
                continue
            }

            // cas_pdf.py: inst_label CDSL if acc_type or file_type.
            val instLabel = if ("CDSL" in accType ||
                sourceKind == SourceKind.CDSL_CAS
            ) {
                "CDSL"
            } else {
                "NSDL"
            }
            val extId = if (acc.dpId.isNotEmpty() || acc.clientId.isNotEmpty()) {
                acc.dpId + acc.clientId
            } else {
                acc.name.ifEmpty { "DEMAT" }
            }
            val holdingsSum = equities.fold(BigDecimal.ZERO) { a, e -> a + e.value.abs() } +
                mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + m.value.abs() }
            val reportedBalance = acc.balance.abs()
            if (sourceKind == SourceKind.NSDL_CAS || instLabel == "NSDL") {
                if (reportedBalance - holdingsSum > BigDecimal("1.00")) {
                    warnings += "$instLabel Demat Account (${acc.name.ifEmpty { extId }}): " +
                        "the holdings read add up to $holdingsSum but the " +
                        "statement total is $reportedBalance. A holding row " +
                        "or a whole section may not have been read."
                }
            } else if (equities.isEmpty() && mutualFunds.isEmpty() &&
                reportedBalance > BigDecimal("1.00")
            ) {
                warnings += "$instLabel Demat Account (${acc.name.ifEmpty { extId }}): " +
                    "the statement reports $reportedBalance but no " +
                    "holdings rows were read. A holding row or a whole " +
                    "section may not have been read."
            } else if (reportedBalance > BigDecimal("1.00") &&
                (reportedBalance - holdingsSum).abs() > BigDecimal("1.00")
            ) {
                // Statement-total reconciliation (cas_pdf.py balance
                // check): quantify the mismatch before commit.
                val diff = reportedBalance - holdingsSum
                warnings += "$instLabel Demat Account (${acc.name.ifEmpty { extId }}): " +
                    "the holdings read add up to $holdingsSum but the " +
                    "statement total is $reportedBalance " +
                    "(difference $diff). A holding row or a whole " +
                    "section may not have been read - check the " +
                    "MF folio / UCC section against the statement."
            }
            val accountMasked = maskAccountRef(extId)

            // 1. Demat equities & ETFs (INF already routed to MF by casparser)
            for (eq in equities) {
                if (eq.isin.isBlank()) { noIsinRows++; continue }
                val qty = eq.numShares.abs()
                if (qty.signum() <= 0) { zeroQtyRows++; continue }
                anyOpening = true
                holdings += ParsedHolding(
                    source = sourceKind,
                    sourceRow = eq.sourceRow,
                    instrument = InstrumentRef(
                        isin = eq.isin.uppercase(),
                        name = eq.name ?: eq.isin,
                    ),
                    quantity = qty,
                    averageCost = null, // _opening_quality(cost_known=false)
                    price = eq.price.abs().takeIf { it.signum() > 0 },
                    currentValue = eq.value.abs().takeIf { it.signum() > 0 },
                    asOfDate = periodEnd,
                    accountMasked = accountMasked,
                    panMasked = panMasked,
                    confidence = 0.9,
                    rawFields = sanitizeRawFields(
                        mapOf(
                            "broker_name" to acc.name,
                            "openingLot" to "true",
                            "holdingKind" to "closing",
                            "costKnown" to "false",
                            "acquiredKnown" to "false",
                        ),
                    ),
                )
            }

            // 2. Demat-held mutual funds
            for (mf in mutualFunds) {
                if (mf.isin.isBlank()) { noIsinRows++; continue }
                val qty = mf.balance.abs()
                if (qty.signum() <= 0) { zeroQtyRows++; continue }
                val costGiven = realTotalCost(mf.totalCost)
                anyOpening = true
                holdings += ParsedHolding(
                    source = sourceKind,
                    sourceRow = mf.sourceRow,
                    instrument = InstrumentRef(
                        isin = mf.isin.uppercase(),
                        name = mf.name ?: mf.isin,
                        folioMasked = mf.folio?.let(::maskAccountRef),
                    ),
                    quantity = qty,
                    averageCost = when {
                        mf.avgCost != null -> mf.avgCost.abs()
                        costGiven != null ->
                            costGiven.divide(qty, 10, RoundingMode.HALF_UP)
                        else -> null
                    },
                    price = mf.nav.abs().takeIf { it.signum() > 0 },
                    currentValue = mf.value.abs().takeIf { it.signum() > 0 },
                    asOfDate = periodEnd,
                    accountMasked = accountMasked,
                    panMasked = panMasked,
                    confidence = 0.9,
                    rawFields = sanitizeRawFields(
                        buildMap {
                            put("broker_name", acc.name)
                            put("openingLot", "true")
                            put("holdingKind", "closing")
                            put("costKnown", (costGiven != null).toString())
                            put("acquiredKnown", "false")
                            mf.ucc?.let { put("ucc", it) }
                        },
                    ),
                )
            }
        }

        if (noIsinRows > 0) {
            warnings += "$noIsinRows holding row(s) had no ISIN and were " +
                "not added. They are usually MF folio rows whose ISIN " +
                "printed on the next line; add them manually or import " +
                "the CAMS/KFintech CAS for those folios."
        }
        if (accounts.isEmpty() || holdings.isEmpty()) {
            // Chavanni raises IngestionError here; Homefolio surfaces a
            // stage-named warning and the caller falls back to legacy.
            val issuer = if (sourceKind == SourceKind.CDSL_CAS) {
                "CDSL"
            } else {
                "NSDL"
            }
            // Round 4: cas_pdf.py raises the NPS-only error only
            // when no accounts were read at all; accounts present
            // but holdings empty is the generic unreadable case,
            // and the NPS-skipped warning below must not duplicate.
            warnings += if (npsSchemeCount > 0 && accounts.isEmpty()) {
                "This $issuer CAS PDF contains only NPS holdings. NPS holdings " +
                    "in a depository CAS are not supported yet (stage: parse)"
            } else {
                "Could not read any accounts or holdings from this $issuer CAS " +
                    "PDF (stage: parse). Its layout may not be supported, or " +
                    "its holdings pages could not be read."
            }
        }
        if (npsSchemeCount > 0 && accounts.isNotEmpty()) {
            warnings += "NPS holdings ($npsSchemeCount schemes) detected in " +
                "Demat CAS; NPS ledger tracking is not yet supported and " +
                "was skipped."
        }
        if (anyOpening) {
            warnings += "Demat CAS statements contain closing holdings (no " +
                "trade dates). A closing balance adds only the units not " +
                "already explained by your other records and updates Reconcile."
        }
        return ParseResult(
            source = sourceKind,
            transactions = emptyList(),
            holdings = holdings,
            panMasked = firstPanMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings,
            skippedRows = noIsinRows + zeroQtyRows,
        )
    }

    private fun parsePeriodFallback(text: String): Pair<LocalDate?, LocalDate?> {
        // Legacy Homefolio period patterns (Cas.kt parsePeriod is private).
        val patterns = listOf(
            Regex(
                """(?i)(?:statement\s+)?period\s*[:\-]?\s*(\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4})\s*(?:to|-)\s*(\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4})""",
            ),
            Regex(
                """(?i)\bfrom\s+(\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4})\s+to\s+(\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4})""",
            ),
        )
        for (pattern in patterns) {
            val m = pattern.find(text) ?: continue
            val start = parseCasDate(m.groupValues[1], null)
            val end = parseCasDate(m.groupValues[2], null)
            if (start != null && end != null) return start to end
        }
        val asOn = Regex(
            """(?i)(?:as\s+on(?:\s+date)?|statement\s+date)\s*[:\-]?\s*(\d{1,2}[-/ ][A-Za-z]{3,9}[-/ ]\d{2,4}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4})""",
        ).find(text)?.groupValues?.get(1)
        return null to parseCasDate(asOn, null)
    }
}
