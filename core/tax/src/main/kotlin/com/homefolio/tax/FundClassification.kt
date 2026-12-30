package com.homefolio.tax

import java.time.LocalDate

/** Who decided a mutual fund's tax class. Only a user override is stored. */
enum class MfClassificationSource {
    /** The AMFI category heading settles it (name used inside mixed headings). */
    AMFI_CATEGORY,

    /** No category known; clear words in the scheme name settle it. Not verified. */
    NAME_HEURISTIC,

    /**
     * Nothing settles it, so the class with the most tax is used
     * (specified fund) until the user sets the class. A guess never
     * understates tax.
     */
    CONSERVATIVE_GUESS,
}

data class MfClassification(
    /** One of [AssetClass.EQUITY_MF], [AssetClass.DEBT_MF_SPECIFIED], [AssetClass.MF_OTHER]. */
    val assetClass: AssetClass,
    val source: MfClassificationSource,
    val note: String,
) {
    val isGuess: Boolean get() = source != MfClassificationSource.AMFI_CATEGORY
}

/**
 * Works out a mutual fund's tax class from its AMFI category when known,
 * otherwise from clear words in the scheme name. Adapted from Chavanni's
 * `core/tax/fund_class.py` (same product family), simplified to the three
 * classes this module models. No CA has reviewed these rules; the user can
 * override the class per holding and the override always wins (mapper).
 *
 * DIVERGENCE (flagged, design decision): with no AMFI category, or a
 * heading Chavanni's exact table does not know, Chavanni guesses
 * specified in both periods whatever the name says (its AMFI fetch
 * settles the class later). Homefolio has no such fetch guarantee
 * offline, so it falls back to the name heuristic below, labelled a
 * guess. Category-present classification follows the oracle's exact
 * heading table and resolvers.
 *
 * The class depends on the sale date: before 1 Apr 2025 a fund with not
 * more than 35% in domestic equity shares was a "specified mutual fund"
 * (gold and overseas funds included); from 1 Apr 2025 only a fund with
 * more than 65% in debt/money-market instruments (or a fund of funds into
 * such funds) is specified. Equity-oriented (>=65% listed domestic
 * equity) is the same in both periods.
 */
object MfTaxClassifier {

    private val EQ = AssetClass.EQUITY_MF
    private val SP = AssetClass.DEBT_MF_SPECIFIED
    private val OT = AssetClass.MF_OTHER

    private fun amfi(cls: AssetClass, note: String) =
        MfClassification(cls, MfClassificationSource.AMFI_CATEGORY, note)

    private fun named(cls: AssetClass, note: String) =
        MfClassification(cls, MfClassificationSource.NAME_HEURISTIC, note)

    private fun guess(cls: AssetClass, note: String) =
        MfClassification(cls, MfClassificationSource.CONSERVATIVE_GUESS, note)

    /** Gold/silver/overseas-equity: specified before Apr 2025, residual after. */
    private fun spThenOther(saleDate: LocalDate, source: MfClassificationSource, note: String) =
        MfClassification(
            if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) SP else OT,
            source, note,
        )

    fun classify(schemeName: String, amfiCategory: String?, saleDate: LocalDate): MfClassification {
        val name = Name(schemeName)
        val category = amfiCategory?.let { norm(insideParens(it)) }?.takeIf { it.isNotBlank() }
        if (category != null) {
            classifyByCategory(category, name, saleDate)?.let { return it }
        }
        return classifyByName(name, saleDate)
    }

    /**
     * Oracle `_Name`: a name read once, with exchange-ticker
     * joined-word matching for a single token (GOLDBEES, KOTAKSILV,
     * NIFTYBANK, HANGSENG...). Patterns below are the oracle's,
     * literal.
     */
    private class Name(raw: String) {
        val text: String = normName(raw)
        private val single: Boolean = " " !in text
        val gold: Boolean = GOLD.containsMatchIn(text) ||
            (single && TICKER_GOLD.containsMatchIn(text))
        val etf: Boolean = ETF.containsMatchIn(text)
        val debt: Boolean = DEBT.containsMatchIn(text) ||
            (single && TICKER_DEBT.containsMatchIn(text))
        val overseas: Boolean = OVERSEAS.containsMatchIn(text) ||
            (single && TICKER_OVERSEAS.containsMatchIn(text))
        val equityIndex: Boolean = EQUITY_INDEX.containsMatchIn(text) ||
            (single && TICKER_EQUITY_INDEX.containsMatchIn(text))

        fun has(pattern: Regex): Boolean = pattern.containsMatchIn(text)
    }

    // ---------------------------------------------------------- category

    private fun classifyByCategory(
        category: String,
        name: Name,
        saleDate: LocalDate,
    ): MfClassification? {
        val c = category
        // Oracle _HEADINGS is an exact table: a heading it does not
        // know settles nothing (substring dispatch would happily
        // classify "Made Up Scheme - Equity Scheme Fund"). Unknown
        // headings fall through to the flagged name heuristic.
        if (c !in KNOWN_HEADINGS) return null
        return when {
            "elss" in c -> amfi(EQ, "ELSS is an equity category: at least 65% in equity.")
            "gold etf" in c || "silver etf" in c ->
                spThenOther(saleDate, MfClassificationSource.AMFI_CATEGORY, GOLD_NOTE)
            "debt etf" in c || "index funds - debt" in c || "debt scheme" in c ||
                "income/debt" in c || c == "gilt" ->
                amfi(SP, "A debt category: SEBI's asset limits leave no room for domestic shares.")
            "aggressive hybrid" in c || "arbitrage" in c || "equity savings" in c ->
                amfi(EQ, "This hybrid category holds at least 65% in equity and equity-related instruments.")
            "balanced hybrid" in c ->
                amfi(OT, "40–60% equity: not equity-oriented, and debt is under 65%.")
            "conservative hybrid" in c ->
                amfi(SP, "75–90% debt and 10–25% equity: specified in both periods.")
            "dynamic asset allocation" in c || "balanced advantage" in c ||
                "multi asset" in c ->
                guess(SP, "SEBI sets no floor for equity in this category, so it does not settle " +
                    "the class: provisionally specified, the class with more tax.")
            // Oracle _LIFE_CYCLE/_CHILDREN are fixed guesses: the
            // name (even "pure debt") does not settle them. Only the
            // retirement solution-oriented headings go through
            // _solution_oriented, where pure debt settles specified.
            "life cycle" in c || "children" in c ->
                guess(SP, "SEBI sets no share of equity for this category: provisionally " +
                    "specified, the class with more tax.")
            "retirement" in c || "solution oriented" in c ->
                if (name.has(PURE_DEBT)) {
                    amfi(SP, DEBT_NOTE)
                } else {
                    guess(SP, "SEBI sets no share of equity for this category: provisionally " +
                        "specified, the class with more tax.")
                }
            "fof overseas" in c || "fund of funds investing overseas" in c ||
                "overseas fund of funds" in c -> overseas(name, saleDate, fromCategory = true)
            "fof domestic" in c || "fund of funds scheme (domestic)" in c ||
                "fund of funds" in c -> domesticFof(name, saleDate, fromCategory = true)
            "sectoral" in c || "thematic" in c ->
                if (name.overseas || name.gold) {
                    indexLike(name, saleDate, defaultEquity = true, fromCategory = true)
                } else {
                    amfi(EQ, "SEBI requires 80% in the sector or theme's equity: equity-oriented.")
                }
            "equity scheme" in c ->
                amfi(EQ, "An equity category: SEBI requires at least 65% in equity and equity-related instruments.")
            "equity etf" in c || "index funds - equity" in c ->
                indexLike(name, saleDate, defaultEquity = true, fromCategory = true)
            "etf" in c || "index" in c ->
                indexLike(name, saleDate, defaultEquity = false, fromCategory = true)
            c == "growth" ->
                guess(SP, "An old closed-ended Growth heading outside SEBI's asset " +
                    "limits: provisionally specified, the class with more tax.")
            c == "income" -> when {
                name.has(LEGACY_HYBRID) ->
                    guess(SP, "A legacy mixed scheme with no stated share of equity: provisionally specified.")
                name.has(FIXED_INCOME_NAME) -> amfi(SP, DEBT_NOTE)
                else -> guess(SP, "An old Income-category scheme whose name does not say what it holds.")
            }
            else -> null // unknown heading: fall through to the name
        }
    }

    // -------------------------------------------------------------- name

    /**
     * Flagged offline divergence (see class doc): no/unknown AMFI
     * category falls back to the name. The patterns and resolver
     * order are still the oracle's; only the source label differs
     * (NAME_HEURISTIC where the oracle would say amfi/guess).
     */
    private fun classifyByName(name: Name, saleDate: LocalDate): MfClassification {
        // Ratio class only for a g-sec hybrid name, as in the oracle.
        if (name.has(GSEC_HYBRID)) return ratioClass(name, saleDate, fromCategory = false)
        return when {
            name.has(FOF) -> domesticFof(name, saleDate, fromCategory = false)
            name.gold -> spThenOther(
                saleDate, MfClassificationSource.NAME_HEURISTIC,
                "$GOLD_NOTE Worked out from the scheme name, not verified.",
            )
            name.overseas -> overseas(name, saleDate, fromCategory = false)
            // Multi-asset (incl. "income plus arbitrage") and other
            // provisional hybrids before the equity-hybrid words:
            // an income-plus-arbitrage fund is not an arbitrage fund.
            name.has(MULTI_ASSET) || name.has(PROVISIONAL_HYBRID) -> guess(
                SP, "This kind of fund can move between equity and debt, so the name does " +
                    "not settle the class: provisionally specified, the class with more tax.",
            )
            name.has(EQUITY_HYBRID) -> named(
                EQ, "Arbitrage, aggressive hybrid and equity savings funds hold at least " +
                    "65% in equity and equity-related instruments. From the scheme name, not verified.",
            )
            name.has(BALANCED_HYBRID) -> named(
                OT, "40–60% equity: not equity-oriented, and debt is under 65%. " +
                    "From the scheme name, not verified.",
            )
            name.debt -> named(
                SP, "$DEBT_NOTE From the scheme name, not verified.",
            )
            name.has(EQUITY_CATEGORY) || name.equityIndex -> named(
                EQ, "The scheme name is an equity category or a domestic share index. " +
                    "From the scheme name, not verified.",
            )
            else -> guess(
                SP, "Not verified: nothing in the scheme name settles this fund's tax class, " +
                    "so the class with more tax (specified fund) is used. Set the class on " +
                    "the holding page if you know it.",
            )
        }
    }

    /**
     * Oracle `_etf_or_index`, in its order: g-sec-hybrid ratio,
     * gold, REIT, overseas, debt, equity index, default. A plain
     * "70:30 bond" name is debt, never ratio-classed; an "equity"
     * word alone is not an equity index.
     */
    private fun indexLike(
        name: Name,
        saleDate: LocalDate,
        defaultEquity: Boolean,
        fromCategory: Boolean,
    ): MfClassification {
        if (name.has(GSEC_HYBRID)) return ratioClass(name, saleDate, fromCategory)
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        return when {
            name.gold -> spThenOther(saleDate, src, GOLD_NOTE)
            name.has(REIT) -> MfClassification(
                if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) SP else OT,
                MfClassificationSource.CONSERVATIVE_GUESS,
                "A mix of REIT units and shares that may hold under 65% domestic " +
                    "shares: provisionally specified for a sale before 1 Apr 2025.",
            )
            name.overseas -> overseas(name, saleDate, fromCategory)
            name.debt -> MfClassification(SP, src, DEBT_NOTE)
            name.equityIndex -> MfClassification(EQ, src, EQUITY_NOTE)
            defaultEquity -> MfClassification(EQ, src, EQUITY_NOTE)
            else -> guess(SP, "The name does not say which index or asset the fund follows.")
        }
    }

    /** Oracle `_overseas`: debt, then shares/property/gold, else guess. */
    private fun overseas(name: Name, saleDate: LocalDate, fromCategory: Boolean): MfClassification {
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        return when {
            name.debt ->
                MfClassification(SP, src, "Overseas debt: specified in both periods.")
            name.has(OVERSEAS_EQUITY) || name.gold ->
                spThenOther(saleDate, src, OVERSEAS_NOTE)
            else -> guess(SP, "An overseas fund whose name does not say whether it holds shares or debt.")
        }
    }

    /**
     * Oracle `_domestic_fof`, in its order: gold, overseas,
     * multi-asset (incl. income plus arbitrage), aggressive hybrid,
     * conservative hybrid, debt, equity category/index (single ETF,
     * then passive, then ordinary equity funds), passive, guess.
     */
    private fun domesticFof(name: Name, saleDate: LocalDate, fromCategory: Boolean): MfClassification {
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        val before = saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)
        return when {
            name.gold -> spThenOther(saleDate, src, GOLD_NOTE)
            name.overseas -> overseas(name, saleDate, fromCategory)
            name.has(MULTI_ASSET) -> guess(
                SP, "A mix of funds that can hold 65% or more in debt funds: provisionally specified.",
            )
            name.has(FOF_AGGRESSIVE) -> MfClassification(
                if (before) SP else OT, src,
                "Equity and debt schemes with debt capped at 35%: not mostly debt.",
            )
            name.has(CONSERVATIVE_HYBRID_NAME) -> guess(
                SP, "A Conservative Hybrid fund of funds: 75-90% in " +
                    "debt-oriented schemes, specified in both periods (guess).",
            )
            name.debt -> MfClassification(SP, src, DEBT_NOTE)
            name.has(EQUITY_CATEGORY) || name.equityIndex -> when {
                // One domestic equity ETF: 90%-in-an-ETF equity test,
                // but the old specified test also literally caught
                // it before 1 Apr 2025 (guess then, settled after).
                name.etf || name.has(BHARAT_22) ->
                    if (before) {
                        guess(SP, "Holds one Indian equity ETF: provisionally specified " +
                            "for a sale before 1 Apr 2025 (old specified test overlap).")
                    } else {
                        MfClassification(EQ, src, "Holds one Indian equity ETF: " +
                            "equity-oriented under the 90%-in-an-ETF test.")
                    }
                name.has(PASSIVE) -> guess(
                    if (before) SP else OT,
                    "A passive fund of funds holding several domestic equity funds: " +
                        "whether that is equity-oriented is not settled.",
                )
                else -> MfClassification(
                    if (before) SP else OT, src,
                    "A fund of ordinary equity funds is not equity-oriented and holds no debt funds.",
                )
            }
            name.has(PASSIVE) -> guess(
                SP, "A passive fund of funds whose name does not say whether " +
                    "it holds domestic equity or debt funds: provisionally specified.",
            )
            else -> guess(SP, "The name does not say what the fund of funds holds.")
        }
    }

    /**
     * Oracle `_ratio_class`, reached only for a g-sec hybrid name
     * ("... Plus 8-13 Yr G-Sec 70:30 ..."): a missing/invalid ratio
     * there is a specified guess, not a fall-through.
     */
    private fun ratioClass(name: Name, saleDate: LocalDate, fromCategory: Boolean): MfClassification {
        val match = RATIO.find(name.text)
        if (match == null ||
            match.groupValues[1].toInt() + match.groupValues[2].toInt() != 100
        ) {
            return guess(SP, "A share index mixed with government bonds, " +
                "and the name gives no split.")
        }
        val equity = match.groupValues[1].toInt()
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        // At least 95% of the money follows the index.
        if (equity * 95 >= 65 * 100) {
            return MfClassification(EQ, src, "$equity% in a domestic share index: equity-oriented.")
        }
        val before = saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)
        val cls = when {
            before && equity * 95 <= 35 * 100 -> SP
            !before && equity < 35 -> SP
            else -> OT
        }
        return MfClassification(
            cls, src,
            "$equity% shares and the rest bonds: " +
                if (cls == SP) "mostly debt, so specified." else "neither equity-oriented nor specified.",
        )
    }

    // ------------------------------------------------------------ reading

    private const val GOLD_NOTE =
        "Gold and silver funds hold no domestic shares, so they are specified for a sale " +
            "before 1 Apr 2025 and not specified from then on."
    private const val OVERSEAS_NOTE =
        "A fund of overseas shares holds no domestic shares: specified for a sale before " +
            "1 Apr 2025, and neither specified nor equity-oriented from then on."
    private const val DEBT_NOTE =
        "Mostly debt and money-market instruments and no domestic shares: specified in both periods."
    private const val EQUITY_NOTE = "Domestic listed shares: equity-oriented."

    // Oracle fund_class.py name patterns, literal. `_w(...)` is a
    // whole-word/phrase match on the normalised name; ticker
    // patterns also match inside a single joined token.
    private fun w(vararg alternatives: String): Regex =
        Regex("(?<![a-z0-9])(?:" + alternatives.joinToString("|") + ")(?![a-z0-9])")

    private val GOLD = w("gold(?:bees|etf|share|case)?", "silver(?:bees|etf|case)?", "silv")
    private val TICKER_GOLD = Regex("gold|silv")
    private val ETF = w("etfs?", "exchange traded funds?", """\w*bees""")
    private val DEBT = w(
        "debt", "bonds?", "gilts?", "g-?secs?", "sdl", "liquid", "overnight",
        "money market", "treasury", "t-?bills?", "crisil", "ibx",
        "fixed maturity", "fixed term", "fixed horizon", "fmp", "interval",
        "floating rate", "1d rate", "target maturity", "income plus",
    )
    private val TICKER_DEBT = Regex("liquid|gsec|bond|gilt|sdl|overnight")
    private val OVERSEAS = w(
        """nasdaq(?:\s*100)?""", "s&p ?500", "s&p global", "hang ?seng",
        """hngsng\w*""", "nyse", """fang\+?""", "mon100", "mafang", "overseas",
        "offshore", "off-shore", "global", "international", "world",
        "emerging markets?", "developed markets?", "europe(?:an)?", "asia(?:n)?",
        "asean", "(?:greater )?china|chinese", "japan(?:ese)?", "taiwan",
        "brazil", "korea", "us", "usa", "united states",
        "msci (?:world|emerging|eafe|acwi|china|japan)",
    )
    private val TICKER_OVERSEAS = Regex("nasdaq|mon100|mafang|hngsng|hangseng|sp500")
    private val OVERSEAS_EQUITY = w(
        "equity", "equities", "stock", "stocks", "dividend yield", "reits?",
        "real estate", "s&p ?500", """nasdaq(?:\s*100)?""", "hang ?seng",
        """hngsng\w*""", "nyse", """fang\+?""", "msci", "innovation",
        "artificial intelligence", "ai", "technology", "tech", "clean energy",
        "brand", "mining", "electric", "autonomous", "consumer", "healthcare",
        "index",
    )
    private val EQUITY_INDEX = w(
        """nifty\w*""", "sensex", "bse", "nse", "msci india", "bharat 22",
        "cpse", "nv20", "mid ?cap", "small ?cap", "midsmall", "next 50",
        "junior", "momentum", "low volatility", "equal weight", "total market",
        "bank(?:ing|s)?", "private bank", "psu bank", "pharma", "it", "auto",
        "infra(?:structure)?", "fmcg", "consumption", "realty", "metal",
        "financial services", "capital markets", "defen[cs]e", "manufacturing",
        "energy", "healthcare",
    )
    private val TICKER_EQUITY_INDEX =
        Regex("nifty|sensex|cpse|nv20|midcap|smallcap|junior|bank|bse")
    private val EQUITY_CATEGORY = w(
        "flexi ?cap", "multi ?cap", "large ?cap", "mid ?cap", "small ?cap",
        "large (?:&|and) mid ?cap", "focused", "contra", "value",
        "dividend yield", "elss", "tax saver", "tax saving", "blue ?chip",
        "equity", "bluechip",
    )
    private val GSEC_HYBRID = Regex("""plus \d+ ?- ?\d+ ?y(?:r|ear)s? (?:g-?sec|gilt)""")
    private val RATIO = Regex("""(?<!\d)(\d{2}) ?: ?(\d{2})(?!\d)""")
    private val REIT = w("reits?")
    private val PURE_DEBT = w("pure debt")
    private val PASSIVE = w("passive")
    private val CONSERVATIVE_HYBRID_NAME = w("conservative hybrid")
    private val FOF_AGGRESSIVE = w("aggressive hybrid")
    private val MULTI_ASSET = w(
        "multi[- ]?asset", "asset allocation", "dynamic asset allocation",
        "income plus arbitrage",
    )
    private val LEGACY_HYBRID = w(
        "blended", "mip", "monthly income", "capital protection",
        "dual advantage", "multiple yield", "balanced",
    )
    private val FIXED_INCOME_NAME = w(
        "fmp", "fixed", "interval", "bond", "gilt", "debt", "liquid",
        "income", "treasury", "cash", "savings", "short term", "floating",
        "duration", "money market",
    )
    // Name-heuristic-only groupings (no oracle counterpart: the
    // oracle guesses specified with no category).
    private val EQUITY_HYBRID = w("arbitrage", "aggressive hybrid", "equity savings")
    private val PROVISIONAL_HYBRID = w(
        "balanced advantage", "conservative hybrid", "retirement",
        "children", "childrens", "life cycle",
    )
    private val BALANCED_HYBRID = w("balanced hybrid")
    private val FOF = w("fund of funds?", "fof")
    private val BHARAT_22 = w("bharat 22")

    /** Oracle `_norm` for scheme names. */
    private fun normName(text: String): String =
        text.lowercase()
            .replace('’', '\'')
            .replace("u.s.", " us ")
            .replace(Regex("[^a-z0-9&+:%.\\- ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Category normalisation: parentheses/slash kept for heading match. */
    private fun norm(text: String): String =
        text.lowercase()
            .replace('’', '\'')
            .replace("u.s.", " us ")
            .replace(Regex("[^a-z0-9&+:%./\\-() ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * "Open Ended Schemes(Equity Scheme - Large Cap Fund)" -> the inner
     * heading. Only the NAVAll wrapper is stripped: headings like
     * "Exchange Traded Funds (ETFs) - Gold ETF" keep their parentheses.
     */
    private fun insideParens(text: String): String =
        Regex("""(?i)schemes\s*\((.*)\)\s*$""").find(text.trim())
            ?.groupValues?.get(1) ?: text

    /**
     * Oracle _HEADING_GROUPS headings, normalised the same way
     * [norm] normalises the incoming category (lowercase, punctuation
     * to spaces). Exact membership only.
     */
    private val HEADING_TEXTS = listOf(
        "Debt Scheme - Banking and PSU Fund", "Debt Scheme - Corporate Bond Fund",
        "Debt Scheme - Credit Risk Fund", "Debt Scheme - Dynamic Bond",
        "Debt Scheme - Gilt Fund", "Debt Scheme - Liquid Fund",
        "Debt Scheme - Long Duration Fund", "Debt Scheme - Low Duration Fund",
        "Debt Scheme - Medium Duration Fund", "Debt Scheme - Medium to Long Duration Fund",
        "Debt Scheme - Money Market Fund", "Debt Scheme - Overnight Fund",
        "Debt Scheme - Short Duration Fund", "Debt Scheme - Ultra Short Duration Fund",
        "Gilt",
        "Income/Debt Oriented Schemes - 10-year Constant Maturity Gilt Fund",
        "Income/Debt Oriented Schemes - Banking and PSU Debt Fund",
        "Income/Debt Oriented Schemes - Corporate Bond Fund",
        "Income/Debt Oriented Schemes - Credit Risk Fund",
        "Income/Debt Oriented Schemes - Dynamic Term Fund",
        "Income/Debt Oriented Schemes - Floating Interest Rates Fund",
        "Income/Debt Oriented Schemes - Gilt Fund",
        "Income/Debt Oriented Schemes - Liquid Fund",
        "Income/Debt Oriented Schemes - Long Term Fund",
        "Income/Debt Oriented Schemes - Medium Term Fund",
        "Income/Debt Oriented Schemes - Medium to Long Term Fund",
        "Income/Debt Oriented Schemes - Money Market Fund",
        "Income/Debt Oriented Schemes - Overnight Fund",
        "Income/Debt Oriented Schemes - Sectoral Fund",
        "Income/Debt Oriented Schemes - Short Term Fund",
        "Income/Debt Oriented Schemes - Ultra Short Term Fund",
        "Income/Debt Oriented Schemes - Ultra Short to Short Term Fund",
        "Income/Debt Oriented Schemes - Fixed Term Plan",
        "Income/Debt Oriented Schemes - Other Debt Scheme",
        "Exchange Traded Funds (ETFs) - Debt ETF", "Index Funds - Debt Funds",
        "Equity Scheme - Contra Fund", "Equity Scheme - Dividend Yield Fund",
        "Equity Scheme - Flexi Cap Fund", "Equity Scheme - Focused Fund",
        "Equity Scheme - Large & Mid Cap Fund", "Equity Scheme - Large Cap Fund",
        "Equity Scheme - Mid Cap Fund", "Equity Scheme - Multi Cap Fund",
        "Equity Scheme - Small Cap Fund", "Equity Scheme - Value Fund",
        "Equity Schemes - Contra Fund", "Equity Schemes - Dividend Yield Fund",
        "Equity Schemes - Flexi Cap Fund", "Equity Schemes - Focused Fund",
        "Equity Schemes - Large & Mid Cap Fund", "Equity Schemes - Large Cap Fund",
        "Equity Schemes - Mid Cap Fund", "Equity Schemes - Multi Cap Fund",
        "Equity Schemes - Small Cap Fund", "Equity Schemes - Value Fund",
        "Equity Scheme - ELSS", "Equity Schemes - ELSS- Tax Saver Fund", "ELSS",
        "Equity Scheme - Sectoral/ Thematic", "Equity Schemes - Sectoral Fund",
        "Equity Schemes - Thematic Fund",
        "Hybrid Scheme - Aggressive Hybrid Fund", "Hybrid Scheme - Arbitrage Fund",
        "Hybrid Scheme - Equity Savings", "Hybrid Schemes - Aggressive Hybrid Fund",
        "Hybrid Schemes - Arbitrage Fund", "Hybrid Schemes - Equity Savings Fund",
        "Hybrid Scheme - Balanced Hybrid Fund", "Hybrid Schemes - Balanced Hybrid Fund",
        "Hybrid Scheme - Conservative Hybrid Fund",
        "Hybrid Schemes - Conservative Hybrid Fund",
        "Hybrid Scheme - Dynamic Asset Allocation or Balanced Advantage",
        "Hybrid Scheme - Multi Asset Allocation",
        "Hybrid Schemes - Balanced Advantage Fund/ Dynamic Asset Allocation",
        "Hybrid Schemes - Multi Asset Allocation Fund",
        "Life Cycle Funds - Life Cycle Fund with Maturity of 10 Years",
        "Life Cycle Funds - Life Cycle Fund with Maturity of 15 Years",
        "Life Cycle Funds - Life Cycle Fund with Maturity of 30 Years",
        "Life Cycle Funds - Life Cycle Fund with Maturity of 5 Years",
        "Children’s Fund - Childrens' Fund",
        "Solution Oriented Scheme - Children’s Fund",
        "Solution Oriented Scheme - Retirement Fund",
        "Solution Oriented Schemes ** - Retirement Fund",
        "Exchange Traded Funds (ETFs) - Gold ETF",
        "Exchange Traded Funds (ETFs) - Silver ETF", "Other Scheme - Gold ETF",
        "Growth", "Income",
        "Exchange Traded Funds (ETFs) - Equity ETF", "Index Funds - Equity Funds",
        "Exchange Traded Funds (ETFs) - Hybrid ETF",
        "Exchange Traded Funds (ETFs) - Other ETF",
        "Exchange Traded Funds (ETFs) - ETFs investing overseas",
        "Index Funds - Hybrid Fund", "Other Scheme - Index Funds",
        "Other Scheme - Other  ETFs",
        "Fund of Funds Scheme (Domestic) - Fund of Funds Scheme (Domestic)",
        "Other Scheme - FoF Domestic",
        "Other Scheme - FoF Overseas",
        "Overseas Fund of Funds - Fund of Funds investing overseas",
    )

    private val KNOWN_HEADINGS: Set<String> = HEADING_TEXTS.map { norm(it) }.toSet()
}
