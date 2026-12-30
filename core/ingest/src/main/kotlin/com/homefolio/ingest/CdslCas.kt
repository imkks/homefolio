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
 *     return}], bonds[]} + statement_period + parse_warnings +
 *     NPS scheme count (count warning only; no NPS amounts/PRAN).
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
 *  - Branch NSDL summary/detailed/bond/MF-folios tables: casparser
 *    nsdl.py is not in the Chavanni tree, so these are positional
 *    templates only (exact data-cell counts). A row matching no
 *    template is a named, counted NeedsReview skip; amounts are
 *    never inferred by magnitude, closing identity, or division.
 *    Summary and detailed tables for one account+section are
 *    exclusive (detailed wins, summary counted as skipped) before
 *    Chavanni's ISIN-only merge (cas_pdf.py:85-123).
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
    // NPS scheme rows are only counted for the Chavanni count
    // warning (cas_pdf.py:688-707: "NPS holdings (N schemes)
    // detected in Demat CAS; ... was skipped"). No NPS amounts,
    // units, NAVs, CRA or PRAN are read or reported.
    private val NPS_SCHEME_MARKER = "nps trust"

    // Constants referenced by the branch NSDL/tab-cell code. Regexes are
    // the main-branch inline forms (v0.4.5) named, not new heuristics:
    // scheme-meta lines per cdsl.py phase 2 as transliterated on main.
    private const val PAGE_BREAK_SENTINEL = "\u0001"
    private val DASH_TOKENS = setOf("-", "--", "NA", "N.A", "N.A.")
    private val SCHEME_NAME_CODE_RE = Regex(
        """Scheme\s*Name\s*:\s*(.+?)\s+Scheme\s*Code\s*:\s*(\S+)""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val FOLIO_NO_LINE_RE = Regex("""Folio\s*No\s*:\s*(\S+)""")
    private val ISIN_UCC_LINE_RE = Regex(
        """ISIN\s*:\s*(\S+)(?:\s+UCC\s*:\s*([\w/]+))?""",
    )
    private val NSDL_DP_CLIENT_RE = Regex(
        """DP\s*ID\s*:\s*(\S+)\s+CLIENT\s*ID\s*:\s*(\S+)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val COUPON_MATURITY_DATE_RE = Regex(
        """^(?:\d{1,2}[-/][A-Za-z]{3,9}[-/]\d{2,4}|\d{1,2}[-/]\d{1,2}[-/]\d{2,4})$""",
    )
    private val PERCENT_TOKEN_RE = Regex("""^-?[\d,]+(?:\.\d+)?%$""")
    private val SPLIT_DISTRIB_PREFIX_RE = Regex(
        """^(?:ARN|Direct|Regular)$""", RegexOption.IGNORE_CASE,
    )
    private val DISTRIB_TOKEN_RE = Regex(
        """^(?:direct|regular|arn(?:-\d+)?)$""", RegexOption.IGNORE_CASE,
    )
    // NSDL consolidated section markers (branch layout; gated to NSDL
    // at the call site so a CDSL line with the same words cannot switch
    // sections). Unsupported sections are named and counted, not read
    // as the previous section.
    private val NSDL_SECTION_MARKER_MAP = mapOf(
        "equities (e)" to "equities",
        "mutual fund folios (f)" to "mfunds",
        "corporate bonds (c)" to "bonds",
        "government securities (g)" to "bonds",
        "debentures (d)" to "bonds",
    )
    private val NSDL_UNSUPPORTED_SECTION_MARKERS = setOf(
        "alternate investment fund (a)",
        "alternative investment fund (a)",
        "preference shares (p)",
        "warrants (w)",
        "commercial paper (cp)",
        "certificate of deposit (cd)",
    )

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
            "MUTUAL FUND FOLIOS (F)" in upper ||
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
    // Unknown printed fields stay null (Model.kt: unknown is null,
    // never 0 or a derived amount). origin tags summary vs detailed
    // tables for exclusivity before Chavanni's ISIN merge.
    private data class EquityRow(
        val isin: String, val name: String?,
        val numShares: BigDecimal?, val price: BigDecimal?, val value: BigDecimal?,
        val sourceRow: Int,
        val origin: String = "detailed",
    )

    private data class MfRow(
        val isin: String, val name: String?,
        val balance: BigDecimal?, val nav: BigDecimal?, val value: BigDecimal?,
        val totalCost: BigDecimal? = null, val avgCost: BigDecimal? = null,
        val ucc: String? = null, val folio: String? = null,
        val pnl: BigDecimal? = null, val returnPct: BigDecimal? = null,
        val distribMode: String? = null,
        val ter: BigDecimal? = null,
        val commission: BigDecimal? = null,
        val sourceRow: Int,
        val origin: String = "detailed",
    )

    private data class BondRow(
        val isin: String, val name: String?,
        val numBonds: BigDecimal?, val value: BigDecimal?,
        val marketPrice: BigDecimal? = null,
        val faceValue: BigDecimal? = null,
        val couponRate: BigDecimal? = null,
        val couponFrequency: String? = null,
        val maturityDate: String? = null,
        val sourceRow: Int,
        val origin: String = "detailed",
    )

    private class DematAccount(
        val name: String, val type: String,
        val dpId: String, val clientId: String,
        val folios: Int, val balance: BigDecimal,
        val ownersPanMasked: List<String>,
    ) {
        val equities = mutableListOf<EquityRow>()
        val mutualFunds = mutableListOf<MfRow>()
        val bonds = mutableListOf<BondRow>()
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

    /**
     * Tab-preserving cells when positioned extraction emitted tabs;
     * whitespace tokens otherwise. Interior blank tab cells are kept
     * as "" placeholders: dropping them shifts every later column
     * left (a blank Current Bal would read Frozen Bal as quantity).
     * Only leading/trailing blanks (extraction padding) are trimmed.
     */
    private fun cellsOf(line: String): List<String> =
        if ('\t' in line) {
            line.split('\t').map { it.trim() }
                .dropWhile { it.isEmpty() }
                .dropLastWhile { it.isEmpty() }
        } else {
            tokens(line)
        }

    /** Flatten tabs to single spaces for regexes/marker checks. */
    private fun flatText(line: String): String =
        if ('\t' in line) line.replace(Regex("""\t+"""), " ") else line

    private data class PagedLine(val page: Int, val lineNumber: Int, val raw: String)

    private fun toPagedLines(text: String): List<PagedLine> {
        var page = 1
        val out = mutableListOf<PagedLine>()
        for ((idx, line) in text.lines().withIndex()) {
            if (line.trim() == PAGE_BREAK_SENTINEL) {
                page++
                continue
            }
            out += PagedLine(page = page, lineNumber = idx + 1, raw = line)
        }
        return out
    }

    private fun isDashOrNa(token: String): Boolean = token.trim() in DASH_TOKENS

    private fun isDataPlaceholderOrNumber(token: String): Boolean {
        val t = token.trim()
        return looksNumeric(t) || t in DASH_TOKENS
    }

    private fun parseNsdlCouponOrDate(token: String): Boolean =
        COUPON_MATURITY_DATE_RE.matches(token.trim())

    fun parse(
        rawText: String,
        sourceKind: SourceKind = SourceKind.CDSL_CAS,
    ): ParseResult {
        // Keep tab cell boundaries intact (positioned extraction emits
        // '\t' between real columns so multi-word names like "ICICI
        // PRUDENTIAL NIFTY 50 ETF" stay one cell). Page-break sentinels
        // (\u0001) scope roster/scheme-meta/holdings phases just like
        // casparser cdsl.py / nsdl.py.
        val text = normalizeCasText(rawText)
        val pagedLines = toPagedLines(text)
        val maxPage = pagedLines.maxOfOrNull { it.page } ?: 1
        // Scope roster to page 2 and scheme-meta/holdings to page >= 3 only
        // when the document actually separates them across pages (matches
        // casparser cdsl.py/nsdl.py without skipping holdings on short PDFs).
        val hasPages = maxPage >= 3 &&
            pagedLines.any {
                it.page == 2 && Regex(
                    """(?i)account\s+type|dp\s*id\s*:|mutual\s+fund\s+folios""",
                ).containsMatchIn(flatText(it.raw))
            } &&
            pagedLines.none {
                it.page == 2 && Regex(
                    """(?i)holding\s+statement\s+as\s+on|mutual\s+fund\s+units\s+held""",
                ).containsMatchIn(flatText(it.raw))
            }
        val lines = pagedLines.map { it.raw }

        // _find_period
        var periodStart: LocalDate? = null
        var periodEnd: LocalDate? = null
        for (line in lines) {
            val m = PERIOD_RE.find(flatText(line)) ?: continue
            periodStart = parseCasDate(m.groupValues[1], null)
            periodEnd = parseCasDate(m.groupValues[2], null)
            break
        }
        if (periodEnd == null) {
            // Homefolio fallback (legacy parsePeriod) so holdings get an
            // as-of date; casparser would leave period empty and Chavanni
            // substitutes today_ist().
            val (s, e) = parsePeriodFallback(flatText(text))
            if (periodStart == null) periodStart = s
            periodEnd = e
        }

        // Phase 1: account roster (casparser: page 2; when no page
        // markers exist, scan whole document with the same recognisers).
        // Owners accumulate under "in the single/joint name(s) of" and
        // reset at the next owner header; each roster row snapshots
        // them. Phase-3 roster-miss accounts get NO owners: reusing
        // pendingOwners there would attribute the last roster holder
        // to an unrelated section (stale-owner leak).
        val accountsByKey = linkedMapOf<Triple<String, String, String>, DematAccount>()
        val orderedAccounts = mutableListOf<DematAccount>()
        var mfFoliosAccount: DematAccount? = null
        var pendingOwners = mutableListOf<String>() // masked PANs only

        var rosterIdx = 0
        while (rosterIdx < pagedLines.size) {
            val pl = pagedLines[rosterIdx]
            rosterIdx++
            if (hasPages && pl.page != 2) continue
            val rawTxt = pl.raw.trim()
            if (rawTxt.isEmpty()) continue
            val txt = flatText(rawTxt).trim()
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
            // Handle a summary demat row whose DP Id/Client Id or
            // balance wrapped onto the next line.
            var dematLine = rawTxt
            if (Regex("""^(CDSL|NSDL)\s+Demat\s+Account\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(txt) &&
                !SUMMARY_DPC_RE.containsMatchIn(txt) &&
                rosterIdx < pagedLines.size &&
                (!hasPages || pagedLines[rosterIdx].page == pl.page)
            ) {
                val nextTxt = pagedLines[rosterIdx].raw.trim()
                if (nextTxt.isNotEmpty() &&
                    !Regex("""^(CDSL|NSDL)\s+Demat\s+Account\b|^Mutual\s+Fund\s+Folios""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(flatText(nextTxt))
                ) {
                    dematLine = "$rawTxt\t$nextTxt"
                    rosterIdx++
                }
            }
            summaryDematRow(dematLine, pendingOwners)?.let { (ac, key) ->
                if (key !in accountsByKey) {
                    accountsByKey[key] = ac
                    orderedAccounts += ac
                }
                return@let
            }
            if (mfFoliosAccount == null) {
                var mfLine = rawTxt
                if (Regex("""^Mutual\s+Fund\s+Folios""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(txt) &&
                    cellsOf(rawTxt).none { looksNumeric(it) } &&
                    rosterIdx < pagedLines.size &&
                    (!hasPages || pagedLines[rosterIdx].page == pl.page)
                ) {
                    val nextTxt = pagedLines[rosterIdx].raw.trim()
                    if (nextTxt.isNotEmpty() && tokens(flatText(nextTxt)).any { looksNumeric(it) }) {
                        mfLine = "$rawTxt\t$nextTxt"
                        rosterIdx++
                    }
                }
                summaryMfFoliosRow(mfLine, pendingOwners)?.let {
                    mfFoliosAccount = it
                    orderedAccounts += it
                }
            }
        }

        // Phase 2: scheme-code -> descriptive entries (cdsl.py phase 2).
        // Bound-scan from page 3 (when page breaks exist) up to the
        // first per-account BO ID / DP ID section header.
        val schemeMeta = linkedMapOf<String, MutableList<MutableMap<String, String>>>()
        var pendingScheme = mutableMapOf<String, String>()
        var schemeIdx = 0
        while (schemeIdx < pagedLines.size) {
            val pl = pagedLines[schemeIdx]
            schemeIdx++
            if (hasPages && pl.page < 3) continue
            val txt = flatText(pl.raw).trim()
            if (txt.isEmpty()) continue
            if (SECTION_BOID_RE.containsMatchIn(txt)) break
            val lookaheadHeader = if ("dp name" in txt.lowercase() && schemeIdx < pagedLines.size) {
                txt + "\n" + flatText(pagedLines[schemeIdx].raw).trim()
            } else null
            if (lookaheadHeader != null && SECTION_BOID_RE.containsMatchIn(lookaheadHeader)) break

            val smInline = SCHEME_NAME_CODE_RE.find(txt)
            if (smInline != null) {
                pendingScheme = mutableMapOf(
                    "scheme_name" to smInline.groupValues[1].replace("\n", " ").replace(Regex("""\s+"""), " ").trim(),
                    "scheme_code" to smInline.groupValues[2].trim(),
                )
                continue
            }
            if (Regex("""Scheme\s*Name\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(txt) &&
                !Regex("""Scheme\s*Code\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(txt) &&
                schemeIdx < pagedLines.size
            ) {
                val combined = txt + " " + flatText(pagedLines[schemeIdx].raw).trim()
                val smWrapped = SCHEME_NAME_CODE_RE.find(combined)
                if (smWrapped != null) {
                    pendingScheme = mutableMapOf(
                        "scheme_name" to smWrapped.groupValues[1].replace("\n", " ").replace(Regex("""\s+"""), " ").trim(),
                        "scheme_code" to smWrapped.groupValues[2].trim(),
                    )
                    schemeIdx++
                    continue
                }
            }
            FOLIO_NO_LINE_RE.find(txt)?.let { fm ->
                pendingScheme["folio"] = fm.groupValues[1].trim()
                return@let
            }
            if (Regex("""ISIN\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(txt)) {
                val im = ISIN_UCC_LINE_RE.find(txt)
                val code = pendingScheme["scheme_code"]
                if (im != null && code != null) {
                    val isinToken = im.groupValues[1].trim().uppercase()
                    if (ISIN_RE.matches(isinToken) || !PARTIAL_ISIN_RE.containsMatchIn(isinToken)) {
                        pendingScheme["isin"] = isinToken
                        val ucc = im.groupValues.getOrNull(2)?.trim().orEmpty()
                        if (ucc.isNotEmpty()) pendingScheme["ucc"] = ucc
                        schemeMeta.getOrPut(code) { mutableListOf() } += pendingScheme.toMutableMap()
                        pendingScheme = mutableMapOf()
                    }
                }
            }
        }

        val inferredIsinNotes = mutableListOf<String>()

        // Phase 3: walk for holdings tables (cdsl.py phase 3 + nsdl.py phase 2).
        var curAccount: DematAccount? = null
        var curMode: String? = null // "equities" | "equities_summary" | "mfunds_summary" | "mf_holdings" | "nsdl_mf_holdings" | "bonds_summary" | "bonds_detailed"
        var curSection: String? = null // "equities" | "mfunds" | "bonds" | "unsupported"
        var curUnsupportedLabel: String? = null
        // Named, counted skips: holding-like rows that match no
        // positional template (NeedsReview) and unsupported-section
        // rows. Never silent, never guessed into amounts.
        val skippedByReason = linkedMapOf<String, MutableList<Int>>()
        fun noteSkip(reason: String, line: Int) {
            skippedByReason.getOrPut(reason) { mutableListOf() } += line
        }
        fun looksLikeHoldingRow(flat: String): Boolean =
            // Any Indian ISIN, incl. IN0 government securities/SGBs.
            Regex("""\bIN[0-9A-Z]{9}\d\b""").containsMatchIn(flat.uppercase())
        var index = 0
        while (index < pagedLines.size) {
            val pl = pagedLines[index]
            val lineNumber = pl.lineNumber
            var rawTxt = pl.raw.trim()
            index++
            if (hasPages && pl.page < 3) continue
            if (rawTxt.isEmpty()) continue
            var txt = flatText(rawTxt).trim()
            var ltxt = txt.lowercase()

            // Multi-line per-account header lookahead: DP Name : ... may wrap
            // BO ID / DP ID / CLIENT ID across 1-2 following lines (making
            // DOT_MATCHES_ALL on SECTION_BOID_RE actually work!).
            if (Regex("""\bDP\s*Name\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(txt) &&
                !SECTION_BOID_RE.containsMatchIn(txt) &&
                !SECTION_DPC_RE.containsMatchIn(txt)
            ) {
                var joined = txt
                var consumed = 0
                for (la in 0 until 2) {
                    if (index + la >= pagedLines.size) break
                    val nextPl = pagedLines[index + la]
                    if (hasPages && nextPl.page != pl.page) break
                    val nextFlat = flatText(nextPl.raw).trim()
                    if (nextFlat.isEmpty()) break
                    joined += "\n" + nextFlat
                    consumed++
                    if (SECTION_BOID_RE.containsMatchIn(joined) || SECTION_DPC_RE.containsMatchIn(joined)) {
                        txt = joined
                        ltxt = txt.lowercase()
                        index += consumed
                        break
                    }
                }
            }

            SECTION_BOID_RE.find(txt)?.let { m ->
                val (typeWord, dpId, clientId) = splitBoId(m.groupValues[2])
                if (typeWord.isNotEmpty()) {
                    curAccount = accountsByKey[accountKey(typeWord, dpId, clientId)]
                    // Divergence: roster scan may miss an account whose
                    // summary row wrapped; create it so holdings are not
                    // dropped (casparser drops them: cur_account None).
                    if (curAccount == null) {
                        val ac = DematAccount(
                            name = m.groupValues[1].replace("\n", " ").replace(Regex("""\s+"""), " ").trim(),
                            type = fullType(typeWord),
                            dpId = dpId, clientId = clientId,
                            folios = 0, balance = BigDecimal.ZERO,
                            ownersPanMasked = emptyList(),
                        )
                        accountsByKey[accountKey(typeWord, dpId, clientId)] = ac
                        orderedAccounts += ac
                        curAccount = ac
                    }
                    curMode = null
                    curSection = null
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
                        name = m.groupValues[1].replace("\n", " ").replace(Regex("""\s+"""), " ").trim(),
                        type = fullType(typeWord),
                        dpId = m.groupValues[2].trim(),
                        clientId = m.groupValues[3].trim(),
                        folios = 0, balance = BigDecimal.ZERO,
                        ownersPanMasked = emptyList(),
                    )
                    accountsByKey[key] = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = null
                curSection = null
            }
            if (SECTION_DPC_RE.containsMatchIn(txt)) continue

            // NSDL per-account header: single-line or 3-line joint form (branch layout; casparser nsdl.py is not in the Chavanni tree).
            if (Regex("""\b(NSDL|CDSL)\b\s+Demat\s+Account""", RegexOption.IGNORE_CASE).containsMatchIn(txt)) {
                var headerText = txt
                var consumed = 0
                if (!NSDL_DP_CLIENT_RE.containsMatchIn(headerText) &&
                    ("account holder" in ltxt || "account holders" in ltxt)
                ) {
                    for (la in 0 until 3) {
                        if (index + la >= pagedLines.size) break
                        val nextPl = pagedLines[index + la]
                        if (hasPages && nextPl.page != pl.page) break
                        val nextFlat = flatText(nextPl.raw).trim()
                        if (nextFlat.isEmpty()) continue
                        headerText += "\n" + nextFlat
                        consumed++
                        if (NSDL_DP_CLIENT_RE.containsMatchIn(headerText)) break
                    }
                }
                val typeM = Regex("""\b(NSDL|CDSL)\b\s+Demat\s+Account""", RegexOption.IGNORE_CASE).find(headerText)
                val dpcM = NSDL_DP_CLIENT_RE.find(headerText)
                if (typeM != null && dpcM != null) {
                    val typeWord = typeM.groupValues[1].uppercase()
                    val dpId = dpcM.groupValues[1].trim()
                    val clientId = dpcM.groupValues[2].trim()
                    val key = accountKey(typeWord, dpId, clientId)
                    curAccount = accountsByKey[key]
                    if (curAccount == null) {
                        val ac = DematAccount(
                            name = typeWord,
                            type = fullType(typeWord),
                            dpId = dpId, clientId = clientId,
                            folios = 0, balance = BigDecimal.ZERO,
                            ownersPanMasked = emptyList(),
                        )
                        accountsByKey[key] = ac
                        orderedAccounts += ac
                        curAccount = ac
                    }
                    curMode = null
                    curSection = null
                    index += consumed
                    continue
                }
            }

            if ("statement of transactions" in ltxt ||
                "transaction statement" in ltxt
            ) {
                // casparser switches holdings mode OFF at the
                // transaction section (Chavanni demat CAS is
                // holdings only, cas_pdf.py:277 _parse_demat_cas);
                // NSDL prints the heading as "Transaction
                // Statement", CDSL as "Statement of Transactions".
                curMode = null
                curSection = null
                curUnsupportedLabel = null
                continue
            }
            if ("holding statement" in ltxt && "as on" in ltxt) {
                if (curAccount == null) {
                    val dematAccounts = orderedAccounts.filter {
                        it.dpId.isNotEmpty() || it.clientId.isNotEmpty()
                    }
                    if (dematAccounts.size == 1) {
                        curAccount = dematAccounts[0]
                    }
                }
                curMode = "equities"
                curSection = "equities"
                continue
            }
            if ("mutual fund units held as on" in ltxt) {
                curAccount = mfFoliosAccount
                if (curAccount == null) {
                    val ac = DematAccount(
                        name = "Mutual Fund Folios", type = "Mutual Fund Folios",
                        dpId = "", clientId = "", folios = 0,
                        balance = BigDecimal.ZERO,
                        ownersPanMasked = emptyList(),
                    )
                    mfFoliosAccount = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = "mf_holdings"
                curSection = "mfunds"
                continue
            }
            if (sourceKind == SourceKind.NSDL_CAS && "mutual fund folios (f)" in ltxt) {
                curAccount = mfFoliosAccount
                if (curAccount == null) {
                    val ac = DematAccount(
                        name = "Mutual Fund Folios", type = "Mutual Fund Folios",
                        dpId = "", clientId = "", folios = 0,
                        balance = BigDecimal.ZERO,
                        ownersPanMasked = emptyList(),
                    )
                    mfFoliosAccount = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = "nsdl_mf_holdings"
                curSection = "mfunds"
                continue
            }

            // NSDL section markers (branch layout) disambiguate headers
            // and prevent unsupported sections (AIF, Preference Shares, etc.)
            // from leaking into the previous section.
            // NSDL-gated: the same words on a CDSL statement must not
            // switch sections (CDSL sections are HOLDING STATEMENT /
            // MUTUAL FUND UNITS HELD above).
            if (sourceKind == SourceKind.NSDL_CAS) {
                val markerKey = txt.lowercase().replace(Regex("""\s+"""), " ")
                val mappedSection = NSDL_SECTION_MARKER_MAP[markerKey]
                if (mappedSection != null) {
                    curSection = mappedSection
                    curUnsupportedLabel = null
                    curMode = null
                    continue
                }
                if (markerKey in NSDL_UNSUPPORTED_SECTION_MARKERS) {
                    curSection = "unsupported"
                    curUnsupportedLabel = txt.trim()
                    curMode = null
                    continue
                }
            }

            // NSDL table-header mode detection (branch layout).
            if (curAccount != null && sourceKind == SourceKind.NSDL_CAS) {
                val nsdlMode = detectNsdlModeFromHeader(txt, curSection)
                if (nsdlMode != null) {
                    curMode = nsdlMode
                    continue
                }
            }

            if (isHoldingsHeader(txt) || isTotalRow(txt)) continue
            val account = curAccount
            val mode = curMode
            if (account == null || mode == null) {
                if (looksLikeHoldingRow(txt)) {
                    when {
                        curSection == "unsupported" -> noteSkip(
                            "unsupported section '${curUnsupportedLabel ?: "unknown"}' " +
                                "holding row(s) not imported (NeedsReview)",
                            lineNumber,
                        )
                        curSection != null -> noteSkip(
                            "holding row(s) in section '$curSection' with no " +
                                "recognised table header/account not imported (NeedsReview)",
                            lineNumber,
                        )
                    }
                }
                continue
            }

            // Wrapped row handling:
            //  1) ISIN/name line with too few numeric/data tokens, data on next line.
            //  2) Folio tail ("82/0") wrapped onto the next line right after an MF row.
            if (index < pagedLines.size && (!hasPages || pagedLines[index].page == pl.page)) {
                val rowCells = cellsOf(rawTxt)
                val numericCount = rowCells.count { isDataPlaceholderOrNumber(it) }
                val nextRaw = pagedLines[index].raw.trim()
                val nextFlat = flatText(nextRaw).trim()
                val nextLower = nextFlat.lowercase()
                val isSectionStop = nextRaw.isEmpty() ||
                    ISIN_RE.matches(cellsOf(nextRaw).firstOrNull().orEmpty()) ||
                    "holding statement" in nextLower ||
                    "statement of transactions" in nextLower ||
                    "transaction statement" in nextLower ||
                    "mutual fund units held" in nextLower ||
                    "mutual fund folios" in nextLower ||
                    isHoldingsHeader(nextFlat) || isTotalRow(nextFlat)
                if (!isSectionStop && numericCount < 3 &&
                    cellsOf(nextRaw).any { looksNumeric(it) }
                ) {
                    rawTxt = if ('\t' in rawTxt || '\t' in nextRaw) "$rawTxt\t$nextRaw" else "$rawTxt $nextRaw"
                    txt = flatText(rawTxt).trim()
                    index++
                }
            }

            // Check for a trailing wrapped folio tail line (e.g. "82/0") on MF rows.
            var wrappedFolioTail: String? = null
            if (mode in setOf("mf_holdings", "nsdl_mf_holdings") &&
                index < pagedLines.size && (!hasPages || pagedLines[index].page == pl.page)
            ) {
                val nextFlat = flatText(pagedLines[index].raw).trim()
                if (Regex("""^\d+/\d+$""").matches(nextFlat)) {
                    wrappedFolioTail = nextFlat
                    index++
                }
            }

            fun <T> counted(row: T?): T? {
                if (row == null && (looksLikeHoldingRow(txt) ||
                        cellsOf(rawTxt).any { MF_FOLIO_RE.matches(it.trim()) })
                ) {
                    noteSkip(
                        "holding row(s) in '$mode' table matching no positional " +
                            "template not imported (NeedsReview)",
                        lineNumber,
                    )
                }
                return row
            }
            when (mode) {
                "equities", "equities_summary" -> {
                    val detailed = mode == "equities"
                    val row = counted(
                        parseHoldingsRow(rawTxt, lineNumber, detailed = detailed),
                    )
                    if (row != null) {
                        if (INF_ISIN_RE.matches(row.isin)) {
                            // ETFs in the demat table route to mutual_funds.
                            account.mutualFunds += MfRow(
                                isin = row.isin, name = row.name,
                                balance = row.numShares, nav = row.price,
                                value = row.value, sourceRow = lineNumber,
                                origin = row.origin,
                            )
                        } else {
                            account.equities += row
                        }
                    }
                }
                "mfunds_summary", "mfunds_detailed" -> {
                    val row = counted(
                        parseHoldingsRow(
                            rawTxt, lineNumber,
                            detailed = mode == "mfunds_detailed",
                        ),
                    )
                    if (row != null) {
                        account.mutualFunds += MfRow(
                            isin = row.isin, name = row.name,
                            balance = row.numShares, nav = row.price,
                            value = row.value, sourceRow = lineNumber,
                            origin = row.origin,
                        )
                    }
                }
                "bonds_summary" -> {
                    counted(parseNsdlBondSummaryRow(rawTxt, lineNumber))
                        ?.let { account.bonds += it }
                }
                "bonds_detailed" -> {
                    counted(parseNsdlBondDetailedRow(rawTxt, lineNumber))
                        ?.let { account.bonds += it }
                }
                "nsdl_mf_holdings" -> {
                    counted(
                        parseNsdlMfHoldingsRow(
                            rawTxt, lineNumber, wrappedFolioTail, inferredIsinNotes,
                        ),
                    )?.let { account.mutualFunds += it }
                }
                else -> {
                    val row = parseMfHoldingsRow(
                        rawTxt, schemeMeta, inferredIsinNotes, lineNumber, wrappedFolioTail,
                    )
                    if (row == null &&
                        (looksLikeHoldingRow(txt) ||
                            cellsOf(rawTxt).any { MF_FOLIO_RE.matches(it.trim()) })
                    ) {
                        noteSkip(
                            "MF holding row(s) matching no positional template " +
                                "or with no resolvable ISIN not imported (NeedsReview)",
                            lineNumber,
                        )
                    }
                    row?.let { account.mutualFunds += it }
                }
            }
        }

        // Summary/detailed exclusivity per account+section: a
        // summary row whose ISIN the detailed table also read is
        // the same holding printed again, not an extra holding.
        // Drop those summary rows (counted, named) before the
        // Chavanni ISIN merge (cas_pdf.py:85-123 sums by ISIN
        // only). A summary ISIN with no detailed row is kept: the
        // detailed table may have failed to read it (template
        // skip), and dropping it would lose the holding silently
        // behind a counted warning. Exact-qty/value dedup is NOT
        // used, so two genuine equal rows in one table still
        // merge per Chavanni.
        var exclusivitySkipped = 0
        val exclusivityWarnings = mutableListOf<String>()
        for (ac in orderedAccounts) {
            fun <T> exclusive(
                rows: MutableList<T>,
                origin: (T) -> String,
                isin: (T) -> String,
                label: String,
            ) {
                val detailedIsins = rows
                    .filter { origin(it) == "detailed" }
                    .map { isin(it).trim().uppercase() }.toSet()
                if (detailedIsins.isEmpty()) return
                val dropped = rows.count {
                    origin(it) == "summary" &&
                        isin(it).trim().uppercase() in detailedIsins
                }
                if (dropped == 0) return
                rows.removeAll {
                    origin(it) == "summary" &&
                        isin(it).trim().uppercase() in detailedIsins
                }
                exclusivitySkipped += dropped
                exclusivityWarnings += "$dropped summary $label row(s) for " +
                    "${ac.type} (${ac.name}) not added: the detailed $label " +
                    "table for the same account was read instead " +
                    "(summary/detailed exclusivity)"
            }
            exclusive(ac.equities, { it.origin }, { it.isin }, "equities")
            exclusive(ac.mutualFunds, { it.origin }, { it.isin }, "mutual fund")
            exclusive(ac.bonds, { it.origin }, { it.isin }, "bond")
        }
        val templateSkipped = skippedByReason.values.sumOf { it.size }
        val skipWarnings = skippedByReason.map { (reason, lineNos) ->
            "${lineNos.size} $reason - line(s) " +
                lineNos.take(10).joinToString(", ") +
                if (lineNos.size > 10) ", ..." else ""
        }

        // casparser parse_warnings: balance reconciliation per account.
        val parseWarnings = inferredIsinNotes.toMutableList()
        parseWarnings += exclusivityWarnings
        parseWarnings += skipWarnings
        for (ac in orderedAccounts) {
            if (ac.balance.signum() == 0) continue // roster-miss accounts
            val unknownValues = ac.equities.count { it.value == null } +
                ac.mutualFunds.count { it.value == null } +
                ac.bonds.count { it.value == null }
            val holdingsSum = ac.equities.fold(BigDecimal.ZERO) { a, e -> a + (e.value ?: BigDecimal.ZERO) } +
                ac.mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + (m.value ?: BigDecimal.ZERO) } +
                ac.bonds.fold(BigDecimal.ZERO) { a, b -> a + (b.value ?: BigDecimal.ZERO) }
            if (holdingsSum.subtract(ac.balance).abs() > BigDecimal("0.01")) {
                // Unknown values are not zero: a partial sum is
                // named as partial, never presented as the total.
                parseWarnings += "${ac.type} (${ac.name}): parsed holdings value " +
                    "$holdingsSum" +
                    (if (unknownValues > 0) {
                        " (partial: $unknownValues row(s) printed no value)"
                    } else {
                        ""
                    }) +
                    " does not match statement balance ${ac.balance}"
            }
        }

        val npsSchemeCount = lines.count { line ->
            flatText(line).trim().lowercase().startsWith(NPS_SCHEME_MARKER) ||
                cellsOf(line).any {
                    it.trim().lowercase().startsWith(NPS_SCHEME_MARKER)
                }
        }

        return convertDematCas(
            sourceKind = sourceKind,
            accounts = orderedAccounts,
            periodStart = periodStart,
            periodEnd = periodEnd,
            parseWarnings = parseWarnings,
            extraSkippedRows = exclusivitySkipped + templateSkipped,
            npsSchemeCount = npsSchemeCount,
            firstPanMasked = firstHolderPanMasked(flatText(text)),
        )
    }

    /** NSDL table-header mode detection (branch layout templates). */
    private fun detectNsdlModeFromHeader(txt: String, curSection: String?): String? {
        if (Regex("""\b(IN[EF9][0-9A-Z]{8}\d)\b""", RegexOption.IGNORE_CASE).containsMatchIn(txt)) {
            return null
        }
        val low = txt.lowercase().replace("\n", " ")
        if ("folio no" in low && ("average" in low || "total cost" in low)) return "nsdl_mf_holdings"
        if ("current bal" in low && ("market price" in low || "value in" in low)) {
            return when (curSection) {
                "bonds" -> "bonds_detailed"
                "mfunds" -> "mfunds_detailed"
                else -> "equities"
            }
        }
        if ("coupon" in low && ("maturity" in low || "frequency" in low)) return "bonds_summary"
        if ("stock symbol" in low && "company name" in low) return "equities_summary"
        if ("isin description" in low && ("nav" in low || "value in" in low)) return "mfunds_summary"
        return null
    }

    // --- summary-row recognisers (cdsl.py page-2, line-cell form) ---

    private fun summaryDematRow(
        txt: String,
        owners: List<String>,
    ): Pair<DematAccount, Triple<String, String, String>>? {
        // _is_summary_demat_row + _account_from_summary_row: accepts both
        // tab-delimited 4/5-cell forms and flat text lines.
        val flat = flatText(txt).trim()
        val typeMatch = Regex(
            """^(CDSL|NSDL)\s+Demat\s+Account\b(.*)$""",
            RegexOption.IGNORE_CASE,
        ).find(flat) ?: return null
        val dpc = SUMMARY_DPC_RE.find(flat) ?: return null
        val typeWord = typeMatch.groupValues[1].uppercase()
        val cellTokens = if ('\t' in txt) cellsOf(txt) else tokens(flat)
        val numericTokens = cellTokens.filter { looksNumeric(it) }
        val balance = numericTokens.lastOrNull()?.let(::toDecimal) ?: BigDecimal.ZERO
        val folios = numericTokens.getOrNull(numericTokens.size - 2)
            ?.let { toDecimal(it).toInt() } ?: 0
        // Build broker name cleanly without trailing folios/balance numbers.
        var broker = SUMMARY_DPC_RE.replace(typeMatch.groupValues[2], "")
            .replace(Regex("""\s+"""), " ").trim()
        if (numericTokens.size >= 1) {
            val balTok = numericTokens.last()
            if (broker.endsWith(balTok)) broker = broker.removeSuffix(balTok).trim()
        }
        if (numericTokens.size >= 2) {
            val folTok = numericTokens[numericTokens.size - 2]
            if (broker.endsWith(folTok)) broker = broker.removeSuffix(folTok).trim()
        }
        broker = broker.replace(Regex("""\s+"""), " ").trim()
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
        val flat = flatText(txt).trim()
        if (!Regex("""^Mutual\s+Fund\s+Folios""", RegexOption.IGNORE_CASE)
                .containsMatchIn(flat)
        ) return null
        if (SUMMARY_DPC_RE.containsMatchIn(flat)) return null
        val numerics = tokens(flat).filter { looksNumeric(it) }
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
        if ("isin" in ltxt && ("security" in ltxt || "scheme name" in ltxt || "description" in ltxt)) return true
        if ("current" in ltxt && "bal" in ltxt && "market" in ltxt) return true
        return false
    }

    private fun isTotalRow(txt: String): Boolean {
        val low = flatText(txt).trim().lowercase()
        return low.startsWith("sub total") ||
            low.startsWith("sub-total") ||
            low.startsWith("subtotal") ||
            low.startsWith("total") ||
            low.startsWith("grand total")
    }

    /**
     * cdsl.py _parse_holdings_row / NSDL equity row, positional
     * templates only (main v0.4.5: num_shares = first data cell,
     * price = second-last, value = last). No quantity is ever chosen
     * by magnitude or by qty*price closing: a blank/dash printed
     * field stays null, and a row matching no template returns null
     * for the caller to count as NeedsReview.
     *
     * Tab cells: ISIN | Security | data... (security is one cell,
     * possibly blank; blank data cells keep their column).
     * Detailed data: Current Bal first, Market Price second-last,
     * Value last (>=3 data cells; CDSL prints 7).
     * Summary data: exactly Face | Shares | Price | Value (4) or
     * Shares | Price | Value (3); any other count is ambiguous.
     * Flat tokens: the trailing contiguous data block is the data
     * region; a detailed block longer than the 7-cell CDSL template
     * leaves its leading numeric tokens in the security name
     * ("7.50% GOI 2034"), a summary block longer than 4 likewise.
     * A trailing % weight token is a printed column, dropped by
     * position, not by value.
     */
    private fun parseHoldingsRow(
        rawTxt: String,
        lineNumber: Int,
        detailed: Boolean = true,
    ): EquityRow? {
        val hasTabs = '\t' in rawTxt
        val cells = cellsOf(rawTxt)
        if (cells.isEmpty()) return null
        val first = cells[0].split('\n', limit = 2)[0].trim().uppercase()
        if (!ISIN_RE.matches(first)) return null
        val origin = if (detailed) "detailed" else "summary"

        fun row(nameCells: List<String>, data: List<String>): EquityRow? {
            var d = data
            if (d.size >= 4 && PERCENT_TOKEN_RE.matches(d.last().trim())) {
                d = d.dropLast(1)
            }
            val qty: BigDecimal?
            val price: BigDecimal?
            val value: BigDecimal?
            if (detailed) {
                if (d.size < 3) return null
                qty = optDecimal(d.first())
                price = optDecimal(d[d.size - 2])
                value = optDecimal(d.last())
            } else {
                when (d.size) {
                    4 -> {
                        qty = optDecimal(d[1]); price = optDecimal(d[2]); value = optDecimal(d[3])
                    }
                    3 -> {
                        qty = optDecimal(d[0]); price = optDecimal(d[1]); value = optDecimal(d[2])
                    }
                    else -> return null
                }
            }
            val name = nameCells.filter { it.isNotBlank() && it.trim() != "@" }
                .joinToString(" ").ifEmpty { null }
            return EquityRow(
                isin = first, name = name, numShares = qty,
                price = price, value = value, sourceRow = lineNumber,
                origin = origin,
            )
        }

        if (hasTabs) {
            // ISIN | Security | data... ; security may be blank.
            if (cells.size < 5) return null
            val data = cells.drop(2)
            if (data.any {
                    it.isNotEmpty() && !isDataPlaceholderOrNumber(it) &&
                        !PERCENT_TOKEN_RE.matches(it.trim())
                }
            ) return null
            return row(cells.subList(1, 2), data)
        }
        // Flat tokens: trailing contiguous data block.
        var end = cells.size
        if (end > 2 && PERCENT_TOKEN_RE.matches(cells[end - 1].trim())) end--
        var start = end
        while (start > 1 && isDataPlaceholderOrNumber(cells[start - 1])) start--
        val templateCells = if (detailed) 7 else 4
        if (end - start > templateCells) start = end - templateCells
        if (end - start < 3) return null
        return row(cells.subList(1, start), cells.subList(start, end))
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
        // Allow small bare integers in scheme names ("Nifty 50", "Top 100",
        // "360 ONE", "Midcap 150"); only decimals or comma-grouped figures
        // indicate the numeric data region has begun.
        for (i in 1 until minOf(cells.size, 16)) {
            val s = cells[i].trim()
            if (looksNumeric(s) && ('.' in s || ',' in s)) return null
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

    /**
     * cdsl.py _parse_mf_holdings_row (13/7/7-cell templates; supports both
     * tab-delimited cells and flat whitespace tokens).
     *
     * Key fixes over the previous flat-token version:
     *  - Never break on numbers inside scheme names ("SBI Nifty 50 Index",
     *    "360 ONE Focused", "HDFC Top 100", "Target Maturity 2030").
     *  - Handle split distributor tokens ("ARN - 12345", "Direct Plan").
     *  - Handle wrapped folio tails ("82/0") on the next line too.
     *  - Avoid reading trailing "--"/"NA" placeholders as invested/value=0.
     *  - Capture distrib_mode, TER, and commission when present.
     */
    private fun parseMfHoldingsRow(
        rawTxt: String,
        schemeMeta: Map<String, List<Map<String, String>>>,
        notes: MutableList<String>,
        lineNumber: Int,
        wrappedFolioTail: String? = null,
    ): MfRow? {
        val cells = cellsOf(rawTxt)
        if (cells.size < 5) return null
        var isinIdx: Int? = null
        var isin: String? = null
        // Scan all cells for an exact ISIN: an ISIN is unambiguous, and
        // fund names routinely contain numbers (50, 100, 150, 250, 360).
        for (i in cells.indices) {
            val token = cells[i].trim().uppercase()
            if (ISIN_RE.matches(token)) {
                isinIdx = i; isin = token; break
            }
        }
        val nameEnd: Int
        val folioIdx: Int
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
        if (folio != null && wrappedFolioTail != null && FOLIO_TAIL_RE.matches(wrappedFolioTail)) {
            folio += wrappedFolioTail
        }

        var dataStart = folioEnd + 1
        var hasDistribCol = false
        var distribMode: String? = null
        if (dataStart < cells.size) {
            val discTok = cells[dataStart].trim()
            if (discTok.isEmpty()) {
                // Blank distributor cell: the column exists, its value
                // is unknown; advance by position, do not shift data.
                hasDistribCol = true
                dataStart++
            } else if (!looksNumeric(discTok) && !isDashOrNa(discTok)) {
                hasDistribCol = true
                distribMode = discTok
                dataStart++
                // Handle split distributor label ("ARN - 12345", "Direct Plan").
                if (SPLIT_DISTRIB_PREFIX_RE.matches(discTok) && dataStart < cells.size) {
                    val nxt = cells[dataStart].trim()
                    when {
                        nxt == "-" && dataStart + 1 < cells.size -> {
                            distribMode = "$discTok-${cells[dataStart + 1].trim()}"
                            dataStart += 2
                        }
                        !looksNumeric(nxt) && !isDashOrNa(nxt) &&
                            nxt.equals("plan", ignoreCase = true) -> {
                            distribMode = "$discTok $nxt"
                            dataStart++
                        }
                        discTok.equals("ARN", ignoreCase = true) &&
                            Regex("""^\d{3,8}$""").matches(nxt) -> {
                            distribMode = "ARN-$nxt"
                            dataStart++
                        }
                    }
                }
            }
        }
        // Positional data cells: Units | NAV | Invested | Value |
        // TER | Commission | Profit | Return (13-cell CDSL template;
        // reduced rows print Units | NAV | Value). Blank/dash cells
        // keep their column and read as unknown (null) - they are
        // never dropped (that shifts invested into value) and a
        // trailing "--" never turns invested into value. A stray
        // non-numeric cell after data starts matches no template.
        val tailCells = cells.drop(dataStart)
        if (tailCells.any {
                val t = it.trim()
                t.isNotEmpty() && !looksNumeric(t) && t !in DASH_TOKENS &&
                    !PERCENT_TOKEN_RE.matches(t)
            }
        ) return null
        val numerics = tailCells.map { it.trim().removeSuffix("%") }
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

        val balance = optDecimal(numerics[0])
        val nav = optDecimal(numerics[1])
        val invested: BigDecimal?
        val value: BigDecimal?
        if (numerics.size >= 4) {
            invested = optDecimal(numerics[2])
            value = optDecimal(numerics[3])
        } else {
            invested = null
            value = optDecimal(numerics[2])
        }
        val (pnl, ret) = if (value != null) {
            resolveCdslMfPnlReturns(numerics, value, invested, hasDistribCol)
        } else {
            null to null
        }
        // Full 13-cell CDSL layout: ... | invested | value | TER% | [direct] | commission | profit | return%
        var ter: BigDecimal? = null
        var commission: BigDecimal? = null
        if (hasDistribCol && numerics.size >= 7) {
            ter = optDecimal(numerics[4])
            commission = optDecimal(numerics[5])
        }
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
            pnl = pnl, returnPct = ret, distribMode = distribMode,
            ter = ter, commission = commission, sourceRow = lineNumber,
        )
    }

    /**
     * NSDL "Mutual Fund Folios (F)" row, positional template only:
     * ISIN [+ UCC] | Name | Folio | [Distributor] | Units | Avg Cost |
     * Total Cost | NAV | Value | P&L | Return%. Prefixes of that
     * template (5 data cells = through Value, 6 = through P&L) and
     * the reduced Units | NAV | Value (3) are accepted by position.
     * Any other data-cell count is ambiguous and returns null for
     * the caller to count as NeedsReview: value is never the max
     * tail cell and NAV is never value/units.
     */
    private fun parseNsdlMfHoldingsRow(
        rawTxt: String,
        lineNumber: Int,
        wrappedFolioTail: String? = null,
        notes: MutableList<String>,
    ): MfRow? {
        val cells = cellsOf(rawTxt)
        if (cells.size < 4) return null
        var isinIdx: Int? = null
        var isin = ""
        var ucc: String? = null
        for (i in cells.indices) {
            val parts = cells[i].split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            val cand = parts.firstOrNull()?.uppercase().orEmpty()
            if (INF_ISIN_RE.matches(cand) || ISIN_RE.matches(cand)) {
                isinIdx = i
                isin = cand
                if (parts.size > 1) {
                    val u = parts[1].uppercase()
                    if (u !in setOf("NOT AVAILABLE", "NA", "N.A.", "")) ucc = parts[1]
                }
                break
            }
        }
        val iIdx = isinIdx ?: return null
        val nameBefore = if (iIdx > 0) {
            cells.subList(0, iIdx).filter { it.isNotBlank() }
                .joinToString(" ").trim().ifEmpty { null }
        } else null
        var idx = iIdx + 1
        var name = nameBefore
        if (name == null) {
            // Name cells/tokens until the folio cell. A blank name
            // cell is a printed column: name unknown, advance one.
            if (idx < cells.size && cells[idx].isEmpty()) {
                idx++
            } else {
                val nameTokens = mutableListOf<String>()
                while (idx < cells.size &&
                    !MF_FOLIO_RE.matches(cells[idx].replace(",", "")) &&
                    !(looksNumeric(cells[idx]) && ('.' in cells[idx] || ',' in cells[idx]))
                ) {
                    if (idx > iIdx + 1 && looksNumeric(cells[idx]) &&
                        MF_FOLIO_RE.matches(cells[idx])
                    ) break
                    nameTokens += cells[idx]
                    idx++
                }
                name = nameTokens.filter { it.isNotBlank() }
                    .joinToString(" ").trim().ifEmpty { null }
            }
        }
        var folio: String? = null
        if (idx < cells.size) {
            val fTok = cells[idx].trim().replace(",", "")
            when {
                fTok.isEmpty() -> idx++ // blank folio cell keeps its column
                MF_FOLIO_RE.matches(fTok) || FOLIO_TAIL_RE.matches(fTok) -> {
                    folio = fTok
                    idx++
                    if (idx < cells.size &&
                        Regex("""^\d+/\d+$""").matches(cells[idx].trim())
                    ) {
                        folio += cells[idx].trim()
                        idx++
                    }
                }
            }
        }
        if (folio != null && wrappedFolioTail != null &&
            Regex("""^\d+/\d+$""").matches(wrappedFolioTail)
        ) {
            folio += wrappedFolioTail
        }
        // At most one distributor/label cell before the units column;
        // a blank cell there is that column printed empty.
        var distribMode: String? = null
        if (idx < cells.size && !looksNumeric(cells[idx]) && !isDashOrNa(cells[idx])) {
            if (cells[idx].isNotEmpty() && DISTRIB_TOKEN_RE.matches(cells[idx].trim())) {
                distribMode = cells[idx].trim()
            } else if (cells[idx].isNotEmpty()) {
                return null
            }
            idx++
        }
        val tailCells = cells.drop(idx)
        if (tailCells.any {
                val t = it.trim()
                t.isNotEmpty() && !looksNumeric(t) && t !in DASH_TOKENS &&
                    !PERCENT_TOKEN_RE.matches(t)
            }
        ) return null
        val data = tailCells.map { optDecimal(it.trim().removeSuffix("%")) }
        val balance: BigDecimal?
        val avgCost: BigDecimal?
        val totalCost: BigDecimal?
        val nav: BigDecimal?
        val value: BigDecimal?
        var pnl: BigDecimal? = null
        var ret: BigDecimal? = null
        when (data.size) {
            3 -> {
                balance = data[0]; avgCost = null; totalCost = null
                nav = data[1]; value = data[2]
            }
            5, 6, 7 -> {
                balance = data[0]; avgCost = data[1]; totalCost = data[2]
                nav = data[3]; value = data[4]
                if (data.size >= 6) pnl = data[5]
                if (data.size >= 7) ret = data[6]
            }
            else -> return null
        }
        if (balance == null || balance.signum() <= 0) {
            notes += "NSDL MF holding $isin printed no positive units; " +
                "left out (NeedsReview)"
            return null
        }
        return MfRow(
            isin = isin, name = name, balance = balance, nav = nav,
            value = value, totalCost = totalCost, avgCost = avgCost,
            ucc = ucc, folio = folio, pnl = pnl, returnPct = ret,
            distribMode = distribMode, sourceRow = lineNumber,
        )
    }

    /**
     * NSDL bond summary row, positional template only:
     * ISIN | Description | Frequency | Coupon | Maturity |
     * No of Bonds | Face Value | Value. Exactly four numeric cells
     * (coupon, numBonds, faceValue, value) are accepted; any other
     * count is ambiguous (NeedsReview via caller). Market price is
     * not printed in this template and stays null - never value/qty.
     */
    private fun parseNsdlBondSummaryRow(rawTxt: String, lineNumber: Int): BondRow? {
        val cells = cellsOf(rawTxt)
        if (cells.size < 4) return null
        val first = cells[0].split('\n', limit = 2)[0].trim().uppercase()
        if (!ISIN_RE.matches(first)) return null
        if ('\t' in rawTxt) {
            // Exact tab template; blank cells keep their column.
            if (cells.size != 8) return null
            return BondRow(
                isin = first,
                name = cells[1].ifEmpty { null },
                numBonds = optDecimal(cells[5]),
                value = optDecimal(cells[7]),
                marketPrice = null,
                faceValue = optDecimal(cells[6]),
                couponRate = optDecimal(cells[3]),
                couponFrequency = cells[2].ifEmpty { null },
                maturityDate = cells[4].takeIf { parseNsdlCouponOrDate(it) },
                sourceRow = lineNumber,
                origin = "summary",
            )
        }
        var maturityDate: String? = null
        var couponFrequency: String? = null
        val nameParts = mutableListOf<String>()
        val nums = mutableListOf<BigDecimal?>()
        for (i in 1 until cells.size) {
            val c = cells[i].trim()
            when {
                c in DASH_TOKENS -> nums += null
                parseNsdlCouponOrDate(c) && maturityDate == null -> maturityDate = c
                looksNumeric(c) -> nums += toDecimal(c)
                nums.isEmpty() -> {
                    val low = c.lowercase()
                    if (couponFrequency == null &&
                        listOf("annual", "semi", "quarter", "month", "maturity", "once", "twice")
                            .any { it in low }
                    ) {
                        couponFrequency = c
                    } else {
                        nameParts += c
                    }
                }
                else -> return null
            }
        }
        // Blank/dash numeric placeholders keep position, including
        // a dash value in the last column (value unknown, row
        // kept) - the same as the tab template above.
        val data = nums
        if (data.size != 4) return null
        return BondRow(
            isin = first,
            name = nameParts.joinToString(" ").trim().ifEmpty { null },
            numBonds = data[1],
            value = data[3],
            marketPrice = null,
            faceValue = data[2],
            couponRate = data[0],
            couponFrequency = couponFrequency,
            maturityDate = maturityDate,
            sourceRow = lineNumber,
            origin = "summary",
        )
    }

    /** NSDL bond detailed row: same positional holdings template. */
    private fun parseNsdlBondDetailedRow(rawTxt: String, lineNumber: Int): BondRow? {
        val row = parseHoldingsRow(rawTxt, lineNumber, detailed = true) ?: return null
        return BondRow(
            isin = row.isin,
            name = row.name,
            numBonds = row.numShares,
            value = row.value,
            marketPrice = row.price,
            sourceRow = lineNumber,
            origin = "detailed",
        )
    }

    // --- Chavanni cas_pdf.py conversion helpers ---
    /** _real_total_cost: zero means none. */
    private fun realTotalCost(raw: BigDecimal?): BigDecimal? {
        if (raw == null) return null
        val cost = raw.abs()
        return if (cost.signum() > 0) cost else null
    }

    // Chavanni _merge_isin_rows (cas_pdf.py:85-123), line for line:
    // keyed by ISIN only (folio is not part of the key), quantities
    // and values sum, price becomes value/qty when both positive,
    // total_cost sums only when both rows carry a real cost.
    // Summary/detailed double prints are excluded before this merge
    // (exclusivity in parse()). Classified divergence retained from
    // main: an exact qty+value repeat within one table (page-break
    // reprint in extracted text, which casparser atoms would not
    // emit) is read once with a named warning instead of summed;
    // every non-exact row sums exactly as Chavanni sums it.
    // Unknown is null, never zero: merging a known quantity/value
    // with an unknown one gives an unknown total, not the known
    // part presented as the whole. (Chavanni _dec reads a missing
    // casparser field as 0; Homefolio's null extension must not.)
    private fun mergeQty(a: BigDecimal?, b: BigDecimal?): BigDecimal? =
        if (a == null || b == null) null else a + b

    private fun mergeValue(a: BigDecimal?, b: BigDecimal?): BigDecimal? =
        if (a == null || b == null) null else a.abs() + b.abs()

    private fun mergedPrice(
        q: BigDecimal?, v: BigDecimal?, prev: BigDecimal?,
    ): BigDecimal? =
        if (q != null && v != null && q.signum() > 0 && v.signum() > 0) {
            v.divide(q, 10, RoundingMode.HALF_UP)
        } else {
            prev
        }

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
            if (prev.numShares != null && row.numShares != null &&
                prev.value != null && row.value != null &&
                prev.numShares.compareTo(row.numShares) == 0 &&
                prev.value.compareTo(row.value) == 0 &&
                prev.origin == row.origin
            ) {
                warnings += "Exact duplicate holding row for $isin " +
                    "(${row.numShares} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = mergeQty(prev.numShares, row.numShares)
            val v = mergeValue(prev.value, row.value)
            merged[at] = prev.copy(
                numShares = q, value = v,
                price = mergedPrice(q, v, prev.price),
            )
        }
        return merged
    }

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
            if (prev.balance != null && row.balance != null &&
                prev.value != null && row.value != null &&
                prev.balance.compareTo(row.balance) == 0 &&
                prev.value.compareTo(row.value) == 0 &&
                prev.folio == row.folio && prev.origin == row.origin
            ) {
                warnings += "Exact duplicate holding row for $isin " +
                    "(${row.balance} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = mergeQty(prev.balance, row.balance)
            val v = mergeValue(prev.value, row.value)
            val cPrev = realTotalCost(prev.totalCost)
            val cNew = realTotalCost(row.totalCost)
            merged[at] = prev.copy(
                balance = q, value = v,
                nav = mergedPrice(q, v, prev.nav),
                totalCost = if (cPrev != null && cNew != null) cPrev + cNew else null,
                // avgCost was per-row; after an ISIN merge it no
                // longer describes the merged quantity.
                avgCost = null,
            )
        }
        return merged
    }

    private fun mergeBondRows(
        rows: List<BondRow>,
        warnings: MutableList<String>,
    ): List<BondRow> {
        val merged = mutableListOf<BondRow>()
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
            if (prev.numBonds != null && row.numBonds != null &&
                prev.value != null && row.value != null &&
                prev.numBonds.compareTo(row.numBonds) == 0 &&
                prev.value.compareTo(row.value) == 0 &&
                prev.origin == row.origin
            ) {
                warnings += "Exact duplicate bond holding row for $isin " +
                    "(${row.numBonds} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = mergeQty(prev.numBonds, row.numBonds)
            val v = mergeValue(prev.value, row.value)
            merged[at] = prev.copy(
                numBonds = q,
                value = v,
                marketPrice = mergedPrice(q, v, prev.marketPrice),
            )
        }
        return merged
    }

    /**
     * Chavanni `_parse_demat_cas` (cas_pdf.py:277) → ParseResult.
     * Same order: merge, MF-folios pseudo-account first-class, balance
     * warnings, equities, demat MFs, bonds/SGBs, NPS warning, opening-balance warning.
     */
    private fun convertDematCas(
        sourceKind: SourceKind,
        accounts: List<DematAccount>,
        periodStart: LocalDate?,
        periodEnd: LocalDate?,
        parseWarnings: List<String>,
        extraSkippedRows: Int = 0,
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
            val bonds = mergeBondRows(acc.bonds, warnings)
            val accType = acc.type.uppercase()
            val isMfFoliosPseudo =
                "MUTUAL FUND FOLIO" in accType ||
                    "MUTUAL FUND FOLIO" in acc.name.uppercase() ||
                    (acc.dpId.isEmpty() && acc.clientId.isEmpty() &&
                        equities.isEmpty() && bonds.isEmpty() && mutualFunds.isNotEmpty())
            val panMasked = acc.ownersPanMasked.firstOrNull() ?: firstPanMasked

            if (isMfFoliosPseudo) {
                for (mf in mutualFunds) {
                    if (mf.isin.isBlank()) { noIsinRows++; continue }
                    val folioExt = mf.folio?.takeIf { it.isNotBlank() } ?: "SOA-MF"
                    val qty = mf.balance?.abs()
                    if (qty == null || qty.signum() <= 0) { zeroQtyRows++; continue }
                    val nav = mf.nav?.abs()
                    val value = mf.value?.abs()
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
                            mf.avgCost != null && mf.avgCost.signum() > 0 -> mf.avgCost.abs()
                            costGiven != null ->
                                costGiven.divide(qty, 10, RoundingMode.HALF_UP)
                            else -> null
                        },
                        price = nav?.takeIf { it.signum() > 0 },
                        currentValue = value,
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
                                    (costGiven != null ||
                                        (mf.avgCost != null && mf.avgCost.signum() > 0)).toString(),
                                )
                                put("acquiredKnown", "false")
                                costGiven?.let { put("total_cost", it.toPlainString()) }
                                mf.ucc?.let { maskAccountRef(it)?.let { masked -> put("ucc", masked) } }
                                mf.pnl?.let { put("pnl", it.toPlainString()) }
                                mf.returnPct?.let { put("return_pct", it.toPlainString()) }
                                mf.distribMode?.let { put("distrib_mode", it) }
                                mf.ter?.let { put("ter", it.toPlainString()) }
                                mf.commission?.let { put("commission", it.toPlainString()) }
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
            val unknownValues = equities.count { it.value == null } +
                mutualFunds.count { it.value == null } +
                bonds.count { it.value == null }
            val holdingsSum = equities.fold(BigDecimal.ZERO) { a, e -> a + (e.value?.abs() ?: BigDecimal.ZERO) } +
                mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + (m.value?.abs() ?: BigDecimal.ZERO) } +
                bonds.fold(BigDecimal.ZERO) { a, b -> a + (b.value?.abs() ?: BigDecimal.ZERO) }
            val partialNote = if (unknownValues > 0) {
                " (partial: $unknownValues row(s) printed no value)"
            } else {
                ""
            }
            val reportedBalance = acc.balance.abs()
            if (sourceKind == SourceKind.NSDL_CAS || instLabel == "NSDL") {
                if (reportedBalance - holdingsSum > BigDecimal("1.00")) {
                    warnings += "$instLabel Demat Account (${acc.name.ifEmpty { maskAccountRef(extId) ?: "demat" }}): " +
                        "the holdings read add up to $holdingsSum$partialNote but the " +
                        "statement total is $reportedBalance. A holding row " +
                        "or a whole section may not have been read."
                }
            } else if (equities.isEmpty() && mutualFunds.isEmpty() && bonds.isEmpty() &&
                reportedBalance > BigDecimal("1.00")
            ) {
                warnings += "$instLabel Demat Account (${acc.name.ifEmpty { maskAccountRef(extId) ?: "demat" }}): " +
                    "the statement reports $reportedBalance but no " +
                    "holdings rows were read. A holding row or a whole " +
                    "section may not have been read."
            } else if (reportedBalance > BigDecimal("1.00") &&
                (reportedBalance - holdingsSum).abs() > BigDecimal("1.00")
            ) {
                // Statement-total reconciliation (cas_pdf.py balance
                // check): quantify the mismatch before commit.
                val diff = reportedBalance - holdingsSum
                warnings += "$instLabel Demat Account (${acc.name.ifEmpty { maskAccountRef(extId) ?: "demat" }}): " +
                    "the holdings read add up to $holdingsSum$partialNote but the " +
                    "statement total is $reportedBalance " +
                    "(difference $diff). A holding row or a whole " +
                    "section may not have been read - check the " +
                    "MF folio / UCC section against the statement."
            }
            val accountMasked = maskAccountRef(extId)

            // 1. Demat equities & ETFs (INF already routed to MF by casparser)
            for (eq in equities) {
                if (eq.isin.isBlank()) { noIsinRows++; continue }
                val qty = eq.numShares?.abs()
                if (qty == null || qty.signum() <= 0) { zeroQtyRows++; continue }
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
                    price = eq.price?.abs()?.takeIf { it.signum() > 0 },
                    currentValue = eq.value?.abs(),
                    asOfDate = periodEnd,
                    accountMasked = accountMasked,
                    panMasked = panMasked,
                    confidence = 0.9,
                    rawFields = sanitizeRawFields(
                        buildMap {
                            if (acc.name.isNotBlank()) put("broker_name", acc.name)
                            put("openingLot", "true")
                            put("holdingKind", "closing")
                            put("costKnown", "false")
                            put("acquiredKnown", "false")
                        },
                    ),
                )
            }

            // 2. Demat-held mutual funds
            for (mf in mutualFunds) {
                if (mf.isin.isBlank()) { noIsinRows++; continue }
                val qty = mf.balance?.abs()
                if (qty == null || qty.signum() <= 0) { zeroQtyRows++; continue }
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
                        mf.avgCost != null && mf.avgCost.signum() > 0 -> mf.avgCost.abs()
                        costGiven != null ->
                            costGiven.divide(qty, 10, RoundingMode.HALF_UP)
                        else -> null
                    },
                    price = mf.nav?.abs()?.takeIf { it.signum() > 0 },
                    currentValue = mf.value?.abs(),
                    asOfDate = periodEnd,
                    accountMasked = accountMasked,
                    panMasked = panMasked,
                    confidence = 0.9,
                    rawFields = sanitizeRawFields(
                        buildMap {
                            if (acc.name.isNotBlank()) put("broker_name", acc.name)
                            put("openingLot", "true")
                            put("holdingKind", "closing")
                            put("costKnown", (costGiven != null || (mf.avgCost != null && mf.avgCost.signum() > 0)).toString())
                            put("acquiredKnown", "false")
                            costGiven?.let { put("total_cost", it.toPlainString()) }
                            mf.ucc?.let { maskAccountRef(it)?.let { masked -> put("ucc", masked) } }
                            mf.pnl?.let { put("pnl", it.toPlainString()) }
                            mf.returnPct?.let { put("return_pct", it.toPlainString()) }
                            mf.distribMode?.let { put("distrib_mode", it) }
                            mf.ter?.let { put("ter", it.toPlainString()) }
                            mf.commission?.let { put("commission", it.toPlainString()) }
                        },
                    ),
                )
            }

            // 3. Demat bonds / SGBs (cas_pdf.py:639-686)
            for (bnd in bonds) {
                if (bnd.isin.isBlank()) { noIsinRows++; continue }
                val qty = bnd.numBonds?.abs()
                if (qty == null || qty.signum() <= 0) { zeroQtyRows++; continue }
                val value = bnd.value?.abs()
                // cas_pdf.py _parse_demat_cas bonds: px = abs(market
                // price) or value/qty when qty > 0.
                val price = bnd.marketPrice?.abs()?.takeIf { it.signum() > 0 }
                    ?: value?.divide(qty, 10, RoundingMode.HALF_UP)
                        ?.takeIf { it.signum() > 0 }
                val nameUpper = bnd.name.orEmpty().uppercase()
                // tranche_for_isin table, not the IN0020 prefix every
                // G-Sec shares (is_mislabelled_gold_bond).
                val isSgb = bnd.isin.uppercase() in SGB_TRANCHE_ISINS ||
                    "SGB" in nameUpper || "SOVEREIGN GOLD" in nameUpper
                anyOpening = true
                holdings += ParsedHolding(
                    source = sourceKind,
                    sourceRow = bnd.sourceRow,
                    instrument = InstrumentRef(
                        isin = bnd.isin.uppercase(),
                        name = bnd.name ?: bnd.isin,
                    ),
                    quantity = qty,
                    averageCost = null,
                    price = price,
                    currentValue = value,
                    asOfDate = periodEnd,
                    accountMasked = accountMasked,
                    panMasked = panMasked,
                    confidence = 0.9,
                    rawFields = sanitizeRawFields(
                        buildMap {
                            if (acc.name.isNotBlank()) put("broker_name", acc.name)
                            put("openingLot", "true")
                            put("holdingKind", if (isSgb) "sgb" else "bond")
                            put("costKnown", "false")
                            put("acquiredKnown", "false")
                            bnd.faceValue?.let { put("face_value", it.toPlainString()) }
                            bnd.couponRate?.let { put("coupon_rate", it.toPlainString()) }
                            bnd.couponFrequency?.let { put("coupon_frequency", it) }
                            bnd.maturityDate?.let { put("maturity_date", it) }
                        },
                    ),
                )
            }
        }

        if (zeroQtyRows > 0) {
            warnings += "$zeroQtyRows holding row(s) printed no positive " +
                "quantity (blank, dash or zero) and were not added (NeedsReview)"
        }
        if (noIsinRows > 0) {
            warnings += "$noIsinRows holding row(s) had no ISIN and were " +
                "not added. They are usually MF folio rows whose ISIN " +
                "printed on the next line; add them manually or import " +
                "the CAMS/KFintech CAS for those folios."
        }
        if (accounts.isEmpty() || holdings.isEmpty()) {
            val issuer = if (sourceKind == SourceKind.CDSL_CAS) {
                "CDSL"
            } else {
                "NSDL"
            }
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
            skippedRows = noIsinRows + zeroQtyRows + extraSkippedRows,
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
