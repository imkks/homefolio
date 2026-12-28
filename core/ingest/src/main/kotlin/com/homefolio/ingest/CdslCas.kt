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
    // casparser/parsers/cdsl.py:121-136 NPS section patterns.
    private val NPS_SP_RE = Regex("""NPS[-\s]*SP\s*:\s*([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val NPS_PRAN_RE = Regex("""PRAN\s*ID\s*:\s*([A-Z0-9]+)""", RegexOption.IGNORE_CASE)
    private val NPS_VALUE_RE = Regex("""Portfolio\s+Value[^\d]*([\d,]+\.\d+)""", RegexOption.IGNORE_CASE)
    private val NPS_TIER_RE = Regex("""\bTIER\s*[-\s]*(I{1,2}|1|2)\b""", RegexOption.IGNORE_CASE)
    private val NPS_ASSET_RE = Regex("""\bSCHEME\s+([A-Za-z])\b""", RegexOption.IGNORE_CASE)
    private val NPS_HOLDING_TEXT_RE = Regex(
        """NPS\s+TRUST|PENSION\s+FUND|MANAGEMENT\s+LIMITED|SCHEME\s+[A-Z0-9]\s*-\s*TIER""",
        RegexOption.IGNORE_CASE,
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
        val distribMode: String? = null,
        val ter: BigDecimal? = null,
        val commission: BigDecimal? = null,
        val sourceRow: Int,
    )

    private data class BondRow(
        val isin: String, val name: String?,
        val numBonds: BigDecimal, val value: BigDecimal,
        val marketPrice: BigDecimal? = null,
        val faceValue: BigDecimal? = null,
        val couponRate: BigDecimal? = null,
        val couponFrequency: String? = null,
        val maturityDate: String? = null,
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

    /** Tab-preserving cells when positioned extraction emitted tabs; whitespace tokens otherwise. */
    private fun cellsOf(line: String): List<String> =
        if ('\t' in line) {
            line.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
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

    private fun closesValue(qty: BigDecimal, price: BigDecimal, value: BigDecimal): Boolean {
        if (qty.signum() <= 0 || price.signum() <= 0 || value.signum() <= 0) return false
        val derived = qty.multiply(price)
        val tol = maxOf(BigDecimal("0.01"), value.abs().multiply(BigDecimal("0.005")))
        return derived.subtract(value).abs() <= tol
    }

    private fun pickBalanceClosing(
        candidates: List<BigDecimal>,
        price: BigDecimal,
        value: BigDecimal,
    ): BigDecimal {
        if (candidates.isEmpty()) return BigDecimal.ZERO
        val positives = candidates.filter { it.signum() > 0 }.ifEmpty { candidates }
        if (price.signum() > 0 && value.signum() > 0) {
            val closed = positives.filter { closesValue(it, price, value) }
            if (closed.size == 1) return closed[0]
        }
        return positives.maxOrNull() ?: BigDecimal.ZERO
    }

    private fun isTruncatedValueFragment(r: BigDecimal, value: BigDecimal): Boolean {
        if (r.signum() <= 0 || r >= value) return false
        val intPart = r.toBigInteger().toString()
        val digits = intPart.length
        if (digits < 4) return false
        val modulus = BigDecimal.TEN.pow(digits)
        return value.subtract(r).remainder(modulus).signum() == 0
    }

    private fun dropValueFragments(
        remaining: List<BigDecimal>,
        lockedValue: BigDecimal,
        totalCost: BigDecimal?,
    ): List<BigDecimal> {
        if (lockedValue.signum() <= 0) return remaining
        val expectedPnl = if (totalCost != null && totalCost.signum() > 0) {
            lockedValue - totalCost
        } else null
        return remaining.filter { r ->
            (expectedPnl != null && relClose(r, expectedPnl)) ||
                !isTruncatedValueFragment(r, lockedValue)
        }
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
        // are NOT cleared per demat row (one holder can have several
        // demat accounts + MF folios under a single owner header).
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
                            ownersPanMasked = pendingOwners.toList(),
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
                        ownersPanMasked = pendingOwners.toList(),
                    )
                    accountsByKey[key] = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = null
                curSection = null
            }
            if (SECTION_DPC_RE.containsMatchIn(txt)) continue

            // NSDL per-account header: single-line or 3-line joint form (nsdl.py:437-479).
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
                            ownersPanMasked = pendingOwners.toList(),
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
                        ownersPanMasked = pendingOwners.toList(),
                    )
                    mfFoliosAccount = ac
                    orderedAccounts += ac
                    curAccount = ac
                }
                curMode = "mf_holdings"
                curSection = "mfunds"
                continue
            }
            if ("mutual fund folios (f)" in ltxt) {
                curAccount = mfFoliosAccount
                if (curAccount == null) {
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
                curMode = "nsdl_mf_holdings"
                curSection = "mfunds"
                continue
            }

            // NSDL section markers (nsdl.py:528-564) disambiguate headers
            // and prevent unsupported sections (AIF, Preference Shares, etc.)
            // from leaking into the previous section.
            val markerCells = cellsOf(rawTxt)
            if (markerCells.size <= 2) {
                val markerKey = txt.lowercase().replace(Regex("""\s+"""), " ")
                val mappedSection = NSDL_SECTION_MARKER_MAP[markerKey]
                if (mappedSection != null) {
                    curSection = mappedSection
                    curMode = null
                    continue
                }
                if (markerKey in NSDL_UNSUPPORTED_SECTION_MARKERS) {
                    curSection = "unsupported"
                    curMode = null
                    continue
                }
            }

            // NSDL table-header mode detection (nsdl.py:482-518).
            if (curAccount != null && sourceKind == SourceKind.NSDL_CAS) {
                val nsdlMode = detectNsdlModeFromHeader(txt, curSection)
                if (nsdlMode != null) {
                    curMode = nsdlMode
                    continue
                }
            }

            if (isHoldingsHeader(txt) || isTotalRow(txt)) continue
            val account = curAccount ?: continue
            val mode = curMode ?: continue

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

            when (mode) {
                "equities" -> {
                    val row = parseHoldingsRow(rawTxt, lineNumber, detailed = true) ?: continue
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
                }
                "equities_summary" -> {
                    val row = parseHoldingsRow(rawTxt, lineNumber, detailed = false) ?: continue
                    if (INF_ISIN_RE.matches(row.isin)) {
                        account.mutualFunds += MfRow(
                            isin = row.isin, name = row.name,
                            balance = row.numShares, nav = row.price,
                            value = row.value, sourceRow = lineNumber,
                        )
                    } else {
                        account.equities += row
                    }
                }
                "mfunds_summary", "mfunds_detailed" -> {
                    val row = parseHoldingsRow(rawTxt, lineNumber, detailed = mode == "mfunds_detailed") ?: continue
                    account.mutualFunds += MfRow(
                        isin = row.isin, name = row.name,
                        balance = row.numShares, nav = row.price,
                        value = row.value, sourceRow = lineNumber,
                    )
                }
                "bonds_summary" -> {
                    parseNsdlBondSummaryRow(rawTxt, lineNumber)?.let { account.bonds += it }
                }
                "bonds_detailed" -> {
                    parseNsdlBondDetailedRow(rawTxt, lineNumber)?.let { account.bonds += it }
                }
                "nsdl_mf_holdings" -> {
                    parseNsdlMfHoldingsRow(rawTxt, lineNumber, wrappedFolioTail, inferredIsinNotes)
                        ?.let { account.mutualFunds += it }
                }
                else -> {
                    parseMfHoldingsRow(rawTxt, schemeMeta, inferredIsinNotes, lineNumber, wrappedFolioTail)
                        ?.let { account.mutualFunds += it }
                }
            }
        }

        // casparser parse_warnings: balance reconciliation per account.
        val parseWarnings = inferredIsinNotes.toMutableList()
        for (ac in orderedAccounts) {
            if (ac.balance.signum() == 0) continue // roster-miss accounts
            val holdingsSum = ac.equities.fold(BigDecimal.ZERO) { a, e -> a + e.value } +
                ac.mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + m.value } +
                ac.bonds.fold(BigDecimal.ZERO) { a, b -> a + b.value }
            if (holdingsSum.subtract(ac.balance).abs() > BigDecimal("0.01")) {
                parseWarnings += "${ac.type} (${ac.name}): parsed holdings value " +
                    "$holdingsSum does not match statement balance ${ac.balance}"
            }
        }

        val npsSummary = parseNpsSection(lines)
        val npsSchemeCount = maxOf(
            npsSummary?.schemes?.size ?: 0,
            lines.count { flatText(it).trim().lowercase().startsWith(NPS_SCHEME_MARKER) },
        )

        val result = convertDematCas(
            sourceKind = sourceKind,
            accounts = orderedAccounts,
            periodStart = periodStart,
            periodEnd = periodEnd,
            parseWarnings = parseWarnings,
            npsSchemeCount = npsSchemeCount,
            firstPanMasked = firstHolderPanMasked(flatText(text)),
        )
        return if (npsSummary != null &&
            (npsSummary.schemes.isNotEmpty() || npsSummary.value != null || npsSummary.pranMasked != null)
        ) {
            result.copy(warnings = result.warnings + npsSummary.toReadableNote())
        } else {
            result
        }
    }

    private data class NpsSchemeRow(
        val scheme: String,
        val tier: String?,
        val assetClass: String?,
        val units: BigDecimal,
        val nav: BigDecimal,
        val value: BigDecimal,
    )

    private data class NpsSummary(
        val pranMasked: String?,
        val npsSp: String?,
        val value: BigDecimal?,
        val schemes: List<NpsSchemeRow>,
    ) {
        fun toReadableNote(): String = buildString {
            append("NPS summary read")
            val header = listOfNotNull(
                npsSp?.let { "CRA $it" },
                pranMasked?.let { "PRAN $it" },
                value?.let { "value INR ${it.setScale(2, RoundingMode.HALF_UP)}" },
            )
            if (header.isNotEmpty()) append(" (${header.joinToString(", ")})")
            if (schemes.isNotEmpty()) {
                append(": ")
                append(
                    schemes.joinToString("; ") { sc ->
                        val meta = listOfNotNull(
                            sc.tier?.let { "Tier $it" },
                            sc.assetClass?.let { "Scheme $it" },
                        ).joinToString(" ")
                        val label = if (meta.isNotEmpty()) "${sc.scheme} [$meta]" else sc.scheme
                        "$label ${sc.units.stripTrailingZeros().toPlainString()} units @ " +
                            "${sc.nav.stripTrailingZeros().toPlainString()} = ${sc.value.setScale(2, RoundingMode.HALF_UP)}"
                    },
                )
            }
            append(". NPS ledger tracking is not yet supported.")
        }
    }

    /** casparser/parsers/cdsl.py:265-402 _parse_nps / _build_nps_scheme. */
    private fun parseNpsSection(lines: List<String>): NpsSummary? {
        var npsSp: String? = null
        var pranMasked: String? = null
        var reportedValue: BigDecimal? = null
        val schemes = mutableListOf<NpsSchemeRow>()
        var mode: String? = null // null | "txn" | "holding"
        val buf = mutableListOf<String>()

        fun flush() {
            if (buf.isEmpty()) return
            val rowCells = buf.flatMap { cellsOf(it) }.filter { it.isNotBlank() }
            buf.clear()
            val numCells = rowCells.filter { looksNumeric(it) }
            val textCells = rowCells.filter { !looksNumeric(it) && it !in DASH_TOKENS }
            val schemeText = textCells.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
            if (NPS_SCHEME_MARKER !in schemeText.lowercase() || numCells.size < 2) return
            val units = toDecimal(numCells[0])
            val nav = toDecimal(numCells[1])
            if (units.signum() <= 0 || nav.signum() <= 0) return
            val tier = NPS_TIER_RE.find(schemeText)?.groupValues?.get(1)?.uppercase()?.let {
                when (it) { "1" -> "I"; "2" -> "II"; else -> it }
            }
            val assetClass = NPS_ASSET_RE.find(schemeText)?.groupValues?.get(1)?.uppercase()
            val value = units.multiply(nav).setScale(2, RoundingMode.HALF_UP)
            schemes += NpsSchemeRow(
                scheme = schemeText.take(120),
                tier = tier,
                assetClass = assetClass,
                units = units,
                nav = nav,
                value = value,
            )
        }

        for (raw in lines) {
            val txt = flatText(raw).trim()
            if (txt.isEmpty()) continue
            val low = txt.lowercase()
            if (npsSp == null) NPS_SP_RE.find(txt)?.let { npsSp = it.groupValues[1] }
            if (pranMasked == null) {
                NPS_PRAN_RE.find(txt)?.let { pranMasked = maskAccountRef(it.groupValues[1]) }
            }
            if ("statement of transactions" in low) {
                flush(); mode = "txn"; continue
            }
            if ("holding statement" in low && "as on" in low) {
                flush(); mode = "holding"; continue
            }
            if ("portfolio value" in low) {
                if (schemes.isNotEmpty() || buf.isNotEmpty()) {
                    NPS_VALUE_RE.find(txt)?.let { reportedValue = toDecimal(it.groupValues[1]) }
                }
                flush(); mode = null; continue
            }
            if ("nps investment summary" in low) {
                flush(); mode = null; continue
            }
            if (mode != "holding") continue
            val startsScheme = cellsOf(raw).any { it.trim().lowercase().startsWith(NPS_SCHEME_MARKER) }
            if (startsScheme) {
                flush()
                buf += raw
            } else if (buf.isNotEmpty() &&
                (cellsOf(raw).any { looksNumeric(it) } || NPS_HOLDING_TEXT_RE.containsMatchIn(txt))
            ) {
                buf += raw
            }
        }
        flush()
        if (schemes.isEmpty() && reportedValue == null && npsSp == null && pranMasked == null) {
            return null
        }
        val total = reportedValue ?: schemes.fold(BigDecimal.ZERO) { acc, s -> acc + s.value }
            .takeIf { schemes.isNotEmpty() }
        return NpsSummary(
            pranMasked = pranMasked,
            npsSp = npsSp,
            value = total,
            schemes = schemes,
        )
    }

    /** nsdl.py:482-518 _detect_mode_from_header. */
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
     * cdsl.py _parse_holdings_row / nsdl.py _parse_equity_row:
     * ISIN | Security | Current Bal | … | Market Price | Value.
     *
     * When tab-delimited cells are present, multi-word names like
     * "ICICI PRUDENTIAL NIFTY 50 ETF", "3M INDIA LTD", "TATA MOTORS - DVR"
     * and "7.50% GOI 2034" stay inside one cell so dataStart is exact.
     * In flat-token fallback mode, scan from the RIGHT for the contiguous
     * trailing data block (numbers/`--`/`NA`) so numbers or hyphens
     * inside company/bond names never masquerade as column boundaries.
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

        val dataStart: Int
        if (hasTabs) {
            var found: Int? = null
            for (i in 1 until cells.size) {
                val t = cells[i].trim()
                if (isDataPlaceholderOrNumber(t)) {
                    found = i
                    break
                }
            }
            dataStart = found ?: return null
        } else {
            // Flat-token mode: walk right-to-left over trailing numeric/dash
            // tokens (skipping an optional trailing % weight column).
            var end = cells.size
            if (end > 2 && PERCENT_TOKEN_RE.matches(cells[end - 1].trim())) end--
            var start = end
            while (start > 1 && isDataPlaceholderOrNumber(cells[start - 1])) {
                start--
            }
            // A name ending in a standalone hyphen before a non-number
            // already stopped the walk; also avoid treating a trailing
            // 4-digit maturity year (e.g. "GOI 2034 100 0 ... 102.50 10250")
            // as Current Bal when the next column closes qty*price ~= value.
            if (end - start >= 4 && MATURITY_YEAR_RE.matches(cells[start].trim())) {
                val yrQty = toDecimal(cells[start])
                val nextQty = toDecimal(cells[start + 1])
                val price = toDecimal(cells[end - 2])
                val value = toDecimal(cells[end - 1])
                if (!closesValue(yrQty, price, value) && closesValue(nextQty, price, value)) {
                    start++
                }
            }
            dataStart = start
            if (end - dataStart < 3) return null
            val name = cells.subList(1, dataStart)
                .filter { it.isNotBlank() && it.trim() != "@" }
                .joinToString(" ").ifEmpty { null }
            val price = toDecimal(cells[end - 2])
            val value = toDecimal(cells[end - 1])
            val qty = pickHoldingsQty(cells.subList(dataStart, end), price, value, detailed)
            return EquityRow(
                isin = first, name = name, numShares = qty,
                price = price, value = value, sourceRow = lineNumber,
            )
        }

        val end = if (cells.size - dataStart >= 4 &&
            PERCENT_TOKEN_RE.matches(cells.last().trim())
        ) {
            cells.size - 1
        } else {
            cells.size
        }
        if (end - dataStart < 3) return null
        val name = cells.subList(1, dataStart)
            .filter { it.isNotBlank() && it.trim() != "@" }
            .joinToString(" ").ifEmpty { null }
        val price = toDecimal(cells[end - 2])
        val value = toDecimal(cells[end - 1])
        val numShares = pickHoldingsQty(cells.subList(dataStart, end), price, value, detailed)
        return EquityRow(
            isin = first,
            name = name,
            numShares = numShares,
            price = price,
            value = value,
            sourceRow = lineNumber,
        )
    }

    private fun pickHoldingsQty(
        dataCells: List<String>,
        price: BigDecimal,
        value: BigDecimal,
        detailed: Boolean,
    ): BigDecimal {
        val numerics = dataCells.filter { looksNumeric(it) }
        if (detailed || numerics.size >= 9) {
            return toDecimal(dataCells.firstOrNull())
        }
        // Classic NSDL summary: face_value, num_shares, price, value.
        if (numerics.size == 4) {
            return toDecimal(numerics[1])
        }
        if (numerics.size >= 3) {
            val candidates = numerics.dropLast(2).map(::toDecimal)
            return pickBalanceClosing(candidates, price, value)
        }
        return toDecimal(dataCells.firstOrNull())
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
            if (!looksNumeric(discTok) && !isDashOrNa(discTok)) {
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
        // Keep interior dash/NA placeholders so invested/value/pnl stay
        // aligned, but trim trailing dash/NA placeholders so a reduced
        // row ("units | nav | value | -- | --") does not read value as 0.
        val rawTail = cells.drop(dataStart).filter {
            looksNumeric(it) || it.trim() in DASH_TOKENS || PERCENT_TOKEN_RE.matches(it.trim())
        }
        val numerics = rawTail.map { it.trim().removeSuffix("%") }.dropLastWhile { it in DASH_TOKENS }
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
            val candInvested = optDecimal(numerics[2])
            val candValue = optDecimal(numerics[3])
            if (candValue == null && candInvested != null) {
                // Slot 3 was a dash placeholder (e.g. reduced row); slot 2 is value.
                invested = null
                value = candInvested
            } else {
                invested = candInvested
                value = candValue ?: BigDecimal.ZERO
            }
        } else {
            invested = null
            value = toDecimal(numerics[2])
        }
        val (pnl, ret) = resolveCdslMfPnlReturns(numerics, value, invested, hasDistribCol)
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
     * nsdl.py:797-1098 _parse_mf_holdings_row for "Mutual Fund Folios (F)":
     * ISIN [+ UCC] | Name | Folio | [DIRECT/ARN] | Units | Avg Cost |
     * Total Cost | NAV | Value | [P&L | Return%]. Uses the arithmetic
     * closing identity (units * nav ~= value) instead of fragile fixed positions.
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
            cells.subList(0, iIdx).joinToString(" ").trim().ifEmpty { null }
        } else null
        var idx = iIdx + 1
        var name = nameBefore
        if (name == null && idx < cells.size &&
            !MF_FOLIO_RE.matches(cells[idx].replace(",", "")) &&
            !looksNumeric(cells[idx])
        ) {
            val nameTokens = mutableListOf<String>()
            while (idx < cells.size &&
                !MF_FOLIO_RE.matches(cells[idx].replace(",", "")) &&
                !(looksNumeric(cells[idx]) && ('.' in cells[idx] || ',' in cells[idx]))
            ) {
                if (idx > iIdx + 1 && looksNumeric(cells[idx]) && MF_FOLIO_RE.matches(cells[idx])) break
                nameTokens += cells[idx]
                idx++
            }
            name = nameTokens.joinToString(" ").trim().ifEmpty { null }
        }
        var folio: String? = null
        if (idx < cells.size) {
            val fTok = cells[idx].trim().replace(",", "")
            if (MF_FOLIO_RE.matches(fTok) || FOLIO_TAIL_RE.matches(fTok)) {
                folio = fTok
                idx++
                if (idx < cells.size && Regex("""^\d+/\d+$""").matches(cells[idx].trim())) {
                    folio += cells[idx].trim()
                    idx++
                }
            }
        }
        if (folio != null && wrappedFolioTail != null && Regex("""^\d+/\d+$""").matches(wrappedFolioTail)) {
            folio += wrappedFolioTail
        }
        // Skip distributor / label tokens before the units column.
        var distribMode: String? = null
        while (idx < cells.size && !looksNumeric(cells[idx]) && !isDashOrNa(cells[idx])) {
            if (distribMode == null && DISTRIB_TOKEN_RE.matches(cells[idx].trim())) {
                distribMode = cells[idx].trim()
            }
            idx++
        }
        val numericValues = cells.drop(idx).mapNotNull { tok ->
            val cleaned = tok.trim().removeSuffix("%")
            if (looksNumeric(cleaned)) toDecimal(cleaned) else null
        }
        if (numericValues.size < 3) return null
        val balance = numericValues[0]
        if (balance.signum() <= 0) return null
        val tail = numericValues.drop(1)
        // Find rightmost closing pair (nav, value) or (nav, invested, value).
        var navIdx: Int? = null
        var valIdx: Int? = null
        var nav = BigDecimal.ZERO
        var value = BigDecimal.ZERO
        for (i in 0 until tail.size - 1) {
            if (closesValue(balance, tail[i], tail[i + 1])) {
                navIdx = i; valIdx = i + 1; nav = tail[i]; value = tail[i + 1]
            }
        }
        for (i in 0 until tail.size - 2) {
            if (closesValue(balance, tail[i], tail[i + 2])) {
                if (navIdx == null || i > navIdx) {
                    navIdx = i; valIdx = i + 2; nav = tail[i]; value = tail[i + 2]
                }
            }
        }
        if (navIdx == null) {
            val maxIdx = tail.indices.maxByOrNull { tail[it] } ?: return null
            valIdx = maxIdx
            value = tail[maxIdx]
            nav = value.divide(balance, 10, RoundingMode.HALF_UP)
            notes += "MF holdings $isin: no closing nav/value pair; inferred from max tail"
        }
        val nIdx = navIdx
        val vIdx = valIdx
        val costTail = if (nIdx != null) tail.subList(0, nIdx) else tail.subList(0, minOf(2, vIdx ?: 0))
        var avgCost: BigDecimal? = null
        var totalCost: BigDecimal? = null
        if (costTail.size >= 2) {
            avgCost = costTail[costTail.size - 2]
            totalCost = costTail.last()
        } else if (costTail.size == 1) {
            totalCost = costTail[0]
        }
        if (nIdx != null && vIdx != null && vIdx == nIdx + 2 && vIdx < tail.size) {
            totalCost = tail[nIdx + 1]
        }
        val consumed = mutableSetOf<Int>()
        if (nIdx != null) {
            consumed.addAll(0..nIdx)
            if (vIdx != null) {
                consumed.add(vIdx)
                if (vIdx == nIdx + 2) consumed.add(nIdx + 1)
            }
        } else if (vIdx != null) {
            consumed.addAll(0 until minOf(2, vIdx))
            consumed.add(vIdx)
        }
        var remaining = tail.indices.filter { it !in consumed }.map { tail[it] }.filter { it.signum() != 0 }
        remaining = dropValueFragments(remaining, value, totalCost)
        var pnl: BigDecimal? = null
        var ret: BigDecimal? = null
        val expectedPnl = if (totalCost != null && totalCost.signum() > 0) value - totalCost else null
        if (remaining.size == 1) {
            val r = remaining[0]
            when {
                expectedPnl != null && relClose(r, expectedPnl) -> pnl = r
                expectedPnl != null && r.abs() < BigDecimal("50") -> ret = r
                else -> pnl = r
            }
        } else if (remaining.size >= 2) {
            if (expectedPnl != null) {
                pnl = remaining.firstOrNull { relClose(it, expectedPnl) }
                    ?: remaining.minByOrNull { (it - expectedPnl).abs() }
                ret = remaining.lastOrNull { it != pnl }
            } else {
                pnl = remaining.first()
                ret = remaining.last()
            }
        }
        return MfRow(
            isin = isin, name = name, balance = balance, nav = nav,
            value = value, totalCost = totalCost, avgCost = avgCost,
            ucc = ucc, folio = folio, pnl = pnl, returnPct = ret,
            distribMode = distribMode, sourceRow = lineNumber,
        )
    }

    /** nsdl.py:1136-1189 _parse_bond_summary_row. */
    private fun parseNsdlBondSummaryRow(rawTxt: String, lineNumber: Int): BondRow? {
        val cells = cellsOf(rawTxt)
        if (cells.size < 4) return null
        val first = cells[0].split('\n', limit = 2)[0].trim().uppercase()
        if (!ISIN_RE.matches(first)) return null
        var maturityDate: String? = null
        var couponFrequency: String? = null
        val nameParts = mutableListOf<String>()
        val nums = mutableListOf<BigDecimal>()
        for (i in 1 until cells.size) {
            val c = cells[i].trim()
            if (c.isEmpty() || c in DASH_TOKENS) continue
            when {
                parseNsdlCouponOrDate(c) && maturityDate == null -> maturityDate = c
                looksNumeric(c) -> nums += toDecimal(c)
                nums.isEmpty() -> {
                    val low = c.lowercase()
                    if (couponFrequency == null &&
                        listOf("annual", "semi", "quarter", "month", "maturity", "once", "twice").any { it in low }
                    ) {
                        couponFrequency = c
                    } else {
                        nameParts += c
                    }
                }
            }
        }
        if (nums.size < 2) return null
        val value = nums.last()
        val couponRate: BigDecimal?
        val numBonds: BigDecimal
        val faceValue: BigDecimal?
        when {
            nums.size >= 4 -> {
                couponRate = nums[0]
                numBonds = nums[1]
                faceValue = nums[2]
            }
            nums.size == 3 -> {
                couponRate = null
                numBonds = nums[0]
                faceValue = nums[1]
            }
            else -> {
                couponRate = null
                numBonds = nums[0]
                faceValue = null
            }
        }
        val marketPrice = if (numBonds.signum() > 0 && value.signum() > 0) {
            value.divide(numBonds, 6, RoundingMode.HALF_UP)
        } else null
        return BondRow(
            isin = first,
            name = nameParts.joinToString(" ").trim().ifEmpty { null },
            numBonds = numBonds,
            value = value,
            marketPrice = marketPrice,
            faceValue = faceValue,
            couponRate = couponRate,
            couponFrequency = couponFrequency,
            maturityDate = maturityDate,
            sourceRow = lineNumber,
        )
    }

    /** nsdl.py:1192-1217 _parse_bond_detailed_row. */
    private fun parseNsdlBondDetailedRow(rawTxt: String, lineNumber: Int): BondRow? {
        val row = parseHoldingsRow(rawTxt, lineNumber, detailed = true) ?: return null
        return BondRow(
            isin = row.isin,
            name = row.name,
            numBonds = row.numShares,
            value = row.value,
            marketPrice = row.price.takeIf { it.signum() > 0 },
            sourceRow = lineNumber,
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

    /** _merge_isin_rows for mutual funds (qty/value/nav/total_cost), keyed by (ISIN, folio). */
    private fun mergeMfRows(
        rows: List<MfRow>,
        warnings: MutableList<String>,
    ): List<MfRow> {
        val merged = mutableListOf<MfRow>()
        val pos = mutableMapOf<String, Int>()
        for (row in rows) {
            val isin = row.isin.trim().uppercase()
            if (isin.isEmpty()) { merged += row; continue }
            val folioKey = row.folio?.trim()?.replace(Regex("""\s+"""), "").orEmpty()
            val key = "$isin|$folioKey"
            val at = pos[key]
            if (at == null) {
                pos[key] = merged.size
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

    /** _merge_isin_rows for bonds/SGBs. */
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
            if (prev.numBonds.compareTo(row.numBonds) == 0 &&
                prev.value.compareTo(row.value) == 0
            ) {
                warnings += "Exact duplicate bond holding row for $isin " +
                    "(${row.numBonds} units) read once, not summed - " +
                    "verify it is a page/summary repeat in review"
                continue
            }
            val q = prev.numBonds + row.numBonds
            val v = prev.value.abs() + row.value.abs()
            merged[at] = prev.copy(
                numBonds = q,
                value = v,
                marketPrice = if (q.signum() > 0 && v.signum() > 0) {
                    v.divide(q, 10, RoundingMode.HALF_UP)
                } else prev.marketPrice,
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
                                costGiven?.let { put("total_cost", it.toPlainString()) }
                                mf.ucc?.let { put("ucc", it) }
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
            val holdingsSum = equities.fold(BigDecimal.ZERO) { a, e -> a + e.value.abs() } +
                mutualFunds.fold(BigDecimal.ZERO) { a, m -> a + m.value.abs() } +
                bonds.fold(BigDecimal.ZERO) { a, b -> a + b.value.abs() }
            val reportedBalance = acc.balance.abs()
            if (sourceKind == SourceKind.NSDL_CAS || instLabel == "NSDL") {
                if (reportedBalance - holdingsSum > BigDecimal("1.00")) {
                    warnings += "$instLabel Demat Account (${acc.name.ifEmpty { extId }}): " +
                        "the holdings read add up to $holdingsSum but the " +
                        "statement total is $reportedBalance. A holding row " +
                        "or a whole section may not have been read."
                }
            } else if (equities.isEmpty() && mutualFunds.isEmpty() && bonds.isEmpty() &&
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
                            if (acc.name.isNotBlank()) put("broker_name", acc.name)
                            put("openingLot", "true")
                            put("holdingKind", "closing")
                            put("costKnown", (costGiven != null).toString())
                            put("acquiredKnown", "false")
                            costGiven?.let { put("total_cost", it.toPlainString()) }
                            mf.ucc?.let { put("ucc", it) }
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
                val qty = bnd.numBonds.abs()
                if (qty.signum() <= 0) { zeroQtyRows++; continue }
                val value = bnd.value.abs()
                val price = bnd.marketPrice?.abs()?.takeIf { it.signum() > 0 }
                    ?: if (value.signum() > 0) value.divide(qty, 10, RoundingMode.HALF_UP) else null
                val nameUpper = bnd.name.orEmpty().uppercase()
                val isSgb = bnd.isin.startsWith("IN0020") ||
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
                    currentValue = value.takeIf { it.signum() > 0 },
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
