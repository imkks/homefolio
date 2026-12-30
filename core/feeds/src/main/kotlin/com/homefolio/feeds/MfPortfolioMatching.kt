package com.homefolio.feeds

import java.util.Locale

/**
 * MF portfolio-disclosure scheme matching. Transliteration of the
 * pure parts of Chavanni `core/feeds/mf_portfolios.py`: scheme-name
 * cleaning, candidate entry matching, newest-entry choice, hedged-row
 * and clean ISIN/industry helpers, month normalisation.
 *
 * NOT here: downloading the captn3m0 portfolio.db.zst archive
 * (multi-GB decompressed; needs a trimmed held-only subset and a
 * licence/size call), storing disclosure rows, look-through
 * coverage sync scheduling. Homefolio's look-through engine
 * ([computeLookThrough]) exists but has no disclosure feed filling
 * it — this matching layer is ready for that feed, it does not
 * pretend the feed exists.
 */
object MfPortfolioMatching {
    private val STOP_WORDS = setOf(
        "direct", "regular", "plan", "growth", "option", "idcw",
        "dividend", "payout", "reinvestment", "reinvest", "bonus",
        "normal", "retail", "institutional", "monthly", "quarterly",
        "annual", "weekly", "daily", "default", "fund", "scheme",
        "mutual", "erstwhile", "formerly",
    )

    private val COMPOUND_REPLACEMENTS = listOf(
        "fund of funds" to "fof",
        "fund of fund" to "fof",
        "flexi cap" to "flexicap",
        "large cap" to "largecap",
        "mid cap" to "midcap",
        "small cap" to "smallcap",
        "multi cap" to "multicap",
        "blue chip" to "bluechip",
        "tax saver" to "taxsaver",
        "nifty 50" to "nifty50",
        "nifty next 50" to "niftynext50",
        "midcap 150" to "midcap150",
        "smallcap 250" to "smallcap250",
        "icici pru" to "icici prudential",
        "absl" to "aditya birla sun life",
        "ppfas" to "parag parikh",
        "kotak mahindra" to "kotak",
        "nippon india" to "nippon",
        "mirae asset" to "mirae",
        "franklin templeton" to "franklin",
    )

    /** `2026-09`, `2026-09-30`, `202609`, `20260930` -> `2026-09`. */
    fun normalizeMonth(raw: String?): String? {
        val s = (raw ?: "").pyStrip()
        if (s.isEmpty()) return null
        Regex("""^(\d{4})-(\d{2})(?:-\d{2})?$""").matchEntire(s)?.let { m ->
            val yr = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            return if (yr in 1990..2100 && mo in 1..12) {
                String.format(Locale.ROOT, "%04d-%02d", yr, mo)
            } else {
                null
            }
        }
        Regex("""^(\d{4})(\d{2})(?:\d{2})?$""").matchEntire(s)?.let { m ->
            val yr = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            if (yr in 1990..2100 && mo in 1..12) return String.format(Locale.ROOT, "%04d-%02d", yr, mo)
        }
        return null
    }

    private val BRACKETED_NOTE_RE = Regex("""\([^()]*\)""")
    private val UNCLOSED_NOTE_RE = Regex("""\([^)]*$""")
    private val DESCRIPTION_TAIL_RE = Regex("""\ban\s+open[\s-]*ended\b.*$""")
    private val HOUSE_CODE_RE = Regex(
        """^\s*([a-z]{2,4}\d{2,3})\s*-\s*(?=[a-z])""", RegexOption.IGNORE_CASE,
    )
    private val SPELLED_IDCW_RE = Regex(
        """\b(?:(?:half yearly|fortnightly|standard|payout|re ?investment|and|of) )*""" +
            """income distribution cum capital withdrawal\b""",
    )

    /** A scheme name as cleaned words in order, filler words kept. */
    fun schemeWords(name: String, amc: String? = null): List<String> {
        var txt = "${amc ?: ""} ${HOUSE_CODE_RE.replace(name, "")}"
            .lowercase(Locale.ROOT)
        while (true) {
            val without = BRACKETED_NOTE_RE.replace(txt, " ")
            if (without == txt) break
            txt = without
        }
        txt = UNCLOSED_NOTE_RE.replace(txt, " ")
        txt = DESCRIPTION_TAIL_RE.replace(txt, " ")
        txt = txt.replace("&", " and ")
        txt = txt.replace(Regex("""[^a-z0-9]+"""), " ")
        txt = txt.pyCollapseWhitespace()
        txt = SPELLED_IDCW_RE.replace(txt, "idcw")
        for ((src, dst) in COMPOUND_REPLACEMENTS) {
            txt = txt.replace(Regex("""\b${Regex.escape(src)}\b"""), dst)
        }
        return txt.split(" ").filter { it.isNotEmpty() }
    }

    /** (canonical joined name, significant tokens) for matching. */
    fun normalizeSchemeName(
        name: String,
        amc: String? = null,
    ): Pair<String, List<String>> {
        val tokens = ArrayList<String>()
        val seen = HashSet<String>()
        for (tok in schemeWords(name, amc)) {
            if (tok in STOP_WORDS) continue
            if (seen.add(tok)) tokens += tok
        }
        return tokens.joinToString(" ") to tokens
    }

    data class HeldScheme(
        val instrumentKey: String,
        val isin: String?,
        val amfiCode: String?,
        val name: String,
        val amc: String?,
        val amfiName: String? = null,
    )

    data class ExternalScheme(
        val schemeId: String,
        val name: String,
        val amc: String?,
    )

    /**
     * External scheme_ids that may be each held instrument (oracle
     * `_candidate_scheme_ids`): ISIN map, then AMFI map, then exact
     * cleaned-name entries (opening-word filter + house-code
     * siblings), then best fuzzy score >= 0.72. AMFI's official name
     * is matched when present; the saved name then counts only exact.
     */
    fun candidateSchemeIds(
        held: List<HeldScheme>,
        external: List<ExternalScheme>,
        isinMap: Map<String, String>,
        amfiMap: Map<String, String>,
    ): Map<String, List<String>> {
        data class ExtIndex(
            val sid: String,
            val norm: String,
            val tokens: Set<String>,
            val amcTokens: Set<String>,
            val isFof: Boolean,
            val isIndex: Boolean,
        )
        val extIndex = ArrayList<ExtIndex>()
        val exactNormLookup = LinkedHashMap<String, MutableList<String>>()
        val extWords = HashMap<String, List<String>>()
        val houseCode = HashMap<String, Pair<String, String>>()
        val sameCode = LinkedHashMap<Pair<String, String>, MutableList<String>>()

        for (sr in external) {
            val sid = sr.schemeId.pyStrip()
            val sname = sr.name.pyStrip()
            val samc = (sr.amc ?: "").pyStrip()
            if (sid.isEmpty() || sname.isEmpty()) continue
            val (normStr, toks) = normalizeSchemeName(sname)
            val amcToks = normalizeSchemeName(samc).second
            val tokSet = toks.toSet()
            extIndex += ExtIndex(
                sid, normStr, tokSet, amcToks.toSet(),
                isFof = "fof" in tokSet,
                isIndex = "index" in tokSet || "nifty" in normStr ||
                    "sensex" in normStr,
            )
            extWords[sid] = schemeWords(sname)
            if (samc.isNotEmpty()) {
                HOUSE_CODE_RE.find(sname)?.let { m ->
                    val key = samc.lowercase(Locale.ROOT) to
                        m.groupValues[1].lowercase(Locale.ROOT)
                    houseCode[sid] = key
                    sameCode.getOrPut(key) { ArrayList() } += sid
                }
            }
            if (normStr.isNotEmpty()) {
                exactNormLookup.getOrPut(normStr) { ArrayList() } += sid
            }
        }

        fun sameFundEntries(normStr: String, heldName: String): List<String> {
            val entries = exactNormLookup[normStr] ?: emptyList()
            val heldWords = schemeWords(heldName)
            val opening = entries.filter { sid ->
                val words = extWords[sid] ?: emptyList()
                heldWords.take(words.size) == words
            }
            val found = opening.ifEmpty { entries }
            val siblings = found.flatMap { sid ->
                houseCode[sid]?.let { sameCode[it] } ?: emptyList()
            }
            return (found + siblings).distinct()
        }

        fun entriesFor(heldName: String, amc: String, exactOnly: Boolean): List<String> {
            val (normHeld, heldToks) = normalizeSchemeName(heldName)
            if (normHeld.isEmpty()) return emptyList()
            if (normHeld in exactNormLookup) {
                return sameFundEntries(normHeld, heldName)
            }
            if (exactOnly) return emptyList()
            val heldSet = heldToks.toSet()
            val heldAmcSet = normalizeSchemeName(amc).second.toSet()
            val heldIsFof = "fof" in heldSet
            val heldIsIdx = "index" in heldSet || "nifty" in normHeld ||
                "sensex" in normHeld
            var bestNorm: String? = null
            var bestScore = 0.0
            for (ext in extIndex) {
                if (ext.tokens.isEmpty()) continue
                if (heldIsFof != ext.isFof || heldIsIdx != ext.isIndex) continue
                val inter = heldSet.intersect(ext.tokens).size
                if (inter == 0) continue
                val union = heldSet.union(ext.tokens).size
                val jaccard = inter.toDouble() / union
                val contain = inter.toDouble() / minOf(heldSet.size, ext.tokens.size)
                var score = 0.65 * jaccard + 0.35 * contain
                if (heldAmcSet.isNotEmpty() && ext.amcTokens.isNotEmpty() &&
                    heldAmcSet.intersect(ext.amcTokens).isNotEmpty()
                ) {
                    score += 0.05
                } else if (ext.amcTokens.isNotEmpty() &&
                    heldSet.intersect(ext.amcTokens).isNotEmpty()
                ) {
                    score += 0.03
                }
                if (score > bestScore) {
                    bestScore = score
                    bestNorm = ext.norm
                }
            }
            return if (bestNorm != null && bestScore >= 0.72) {
                sameFundEntries(bestNorm, heldName)
            } else {
                emptyList()
            }
        }

        val matched = LinkedHashMap<String, List<String>>()
        for (hr in held) {
            val isin = (hr.isin ?: "").pyStrip().uppercase(Locale.ROOT)
            val amfi = (hr.amfiCode ?: "").pyStrip()
            val name = hr.name.pyStrip()
            val amc = (hr.amc ?: "").pyStrip()
            val official = (hr.amfiName ?: "").pyStrip()
            if (isin.isNotEmpty() && isin in isinMap) {
                matched[hr.instrumentKey] = listOf(isinMap.getValue(isin))
                continue
            }
            if (amfi.isNotEmpty() && amfi in amfiMap) {
                matched[hr.instrumentKey] = listOf(amfiMap.getValue(amfi))
                continue
            }
            var entries = entriesFor(official.ifEmpty { name }, amc, exactOnly = false)
            if (entries.isEmpty() && official.isNotEmpty()) {
                entries = entriesFor(name, amc, exactOnly = true)
            }
            if (entries.isNotEmpty()) matched[hr.instrumentKey] = entries
        }
        return matched
    }


    /** Candidate with the newest disclosure month; first when level. */
    fun newestEntry(candidates: List<String>, latestMonth: Map<String, String>): String =
        candidates.maxByOrNull { latestMonth[it] ?: "" } ?: candidates.first()

    fun rowSection(section: String?, subsection: String?): String =
        listOfNotNull(section, subsection)
            .map { it.pyStrip() }.filter { it.isNotEmpty() }.joinToString(" ")

    private val HEDGED_SECTION_RE = Regex(
        "deriv|hedg|future|option", RegexOption.IGNORE_CASE,
    )
    private val HEDGED_NAME_RE = Regex(
        """deriv|hedg|\b(?:futures|options)\b|\b(?:stock|index)\s+future\b|""" +
            """\b(?:future|option)\b(?=\W*$|.*\d)""",
        RegexOption.IGNORE_CASE,
    )

    fun isHedgedRow(section: String?, subsection: String?, name: String): Boolean =
        HEDGED_SECTION_RE.containsMatchIn("${section ?: ""} ${subsection ?: ""}") ||
            HEDGED_NAME_RE.containsMatchIn(name)

    /** ISIN as published, or "" when the text holds no code at all. */
    fun cleanIsin(value: String?): String {
        val s = (value ?: "").pyStrip().uppercase(Locale.ROOT)
        return if (s.any { it.isDigit() }) s else ""
    }

    fun cleanIndustry(value: String?): String? {
        val s = (value ?: "").pyStrip()
        if (s.isEmpty() || s.lowercase(Locale.ROOT) in
            setOf("none", "null", "na", "n/a", "-", "others", "other")
        ) {
            return null
        }
        return s
    }
}
