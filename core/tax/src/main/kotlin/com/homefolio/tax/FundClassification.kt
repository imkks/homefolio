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
        val name = norm(schemeName)
        val category = amfiCategory?.let { norm(insideParens(it)) }?.takeIf { it.isNotBlank() }
        if (category != null) {
            classifyByCategory(category, name, saleDate)?.let { return it }
        }
        return classifyByName(name, saleDate)
    }

    // ---------------------------------------------------------- category

    private fun classifyByCategory(
        category: String,
        name: String,
        saleDate: LocalDate,
    ): MfClassification? {
        val c = category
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
            "retirement" in c || "children" in c || "solution oriented" in c ||
                "life cycle" in c ->
                guess(SP, "SEBI sets no share of equity for this category: provisionally " +
                    "specified, the class with more tax.")
            "fof overseas" in c || "fund of funds investing overseas" in c ||
                "overseas fund of funds" in c -> overseas(name, saleDate, fromCategory = true)
            "fof domestic" in c || "fund of funds scheme (domestic)" in c ||
                "fund of funds" in c -> domesticFof(name, saleDate, fromCategory = true)
            "sectoral" in c || "thematic" in c ->
                if (isOverseas(name) || isGold(name)) {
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
                hasAny(name, LEGACY_HYBRID) ->
                    guess(SP, "A legacy mixed scheme with no stated share of equity: provisionally specified.")
                hasAny(name, DEBT_WORDS) -> amfi(SP, DEBT_NOTE)
                else -> guess(SP, "An old Income-category scheme whose name does not say what it holds.")
            }
            else -> null // unknown heading: fall through to the name
        }
    }

    // -------------------------------------------------------------- name

    private fun classifyByName(name: String, saleDate: LocalDate): MfClassification {
        ratioClass(name, saleDate, fromCategory = false)?.let { return it }
        return when {
            isFof(name) -> domesticFof(name, saleDate, fromCategory = false)
            isGold(name) -> spThenOther(
                saleDate, MfClassificationSource.NAME_HEURISTIC,
                "$GOLD_NOTE Worked out from the scheme name, not verified.",
            )
            isOverseas(name) -> overseas(name, saleDate, fromCategory = false)
            hasAny(name, EQUITY_HYBRID_WORDS) -> named(
                EQ, "Arbitrage, aggressive hybrid and equity savings funds hold at least " +
                    "65% in equity and equity-related instruments. From the scheme name, not verified.",
            )
            hasAny(name, PROVISIONAL_HYBRID_WORDS) -> guess(
                SP, "This kind of fund can move between equity and debt, so the name does " +
                    "not settle the class: provisionally specified, the class with more tax.",
            )
            hasAny(name, listOf("balanced hybrid")) -> named(
                OT, "40–60% equity: not equity-oriented, and debt is under 65%. " +
                    "From the scheme name, not verified.",
            )
            hasAny(name, DEBT_WORDS) -> named(
                SP, "$DEBT_NOTE From the scheme name, not verified.",
            )
            hasAny(name, EQUITY_WORDS) -> named(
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

    /** Index/ETF headings: the index named decides. */
    private fun indexLike(
        name: String,
        saleDate: LocalDate,
        defaultEquity: Boolean,
        fromCategory: Boolean,
    ): MfClassification {
        ratioClass(name, saleDate, fromCategory)?.let { return it }
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        return when {
            isGold(name) -> spThenOther(saleDate, src, GOLD_NOTE)
            isOverseas(name) -> overseas(name, saleDate, fromCategory)
            hasAny(name, DEBT_WORDS) -> MfClassification(SP, src, DEBT_NOTE)
            hasAny(name, EQUITY_WORDS) -> MfClassification(EQ, src, EQUITY_NOTE)
            defaultEquity -> MfClassification(EQ, src, EQUITY_NOTE)
            else -> guess(SP, "The name does not say which index or asset the fund follows.")
        }
    }

    private fun overseas(name: String, saleDate: LocalDate, fromCategory: Boolean): MfClassification {
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        return when {
            hasAny(name, DEBT_WORDS) ->
                MfClassification(SP, src, "Overseas debt: specified in both periods.")
            hasAny(name, OVERSEAS_EQUITY_WORDS) || isGold(name) ->
                spThenOther(saleDate, src, OVERSEAS_NOTE)
            else -> guess(SP, "An overseas fund whose name does not say whether it holds shares or debt.")
        }
    }

    private fun domesticFof(name: String, saleDate: LocalDate, fromCategory: Boolean): MfClassification {
        val src = if (fromCategory) {
            MfClassificationSource.AMFI_CATEGORY
        } else {
            MfClassificationSource.NAME_HEURISTIC
        }
        return when {
            isGold(name) -> spThenOther(saleDate, src, GOLD_NOTE)
            isOverseas(name) -> overseas(name, saleDate, fromCategory)
            hasAny(name, PROVISIONAL_HYBRID_WORDS) -> guess(
                SP, "A mix of funds that can hold 65% or more in debt funds: provisionally specified.",
            )
            hasAny(name, listOf("aggressive hybrid")) ->
                MfClassification(
                    if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) SP else OT,
                    src,
                    "A fund of funds holding equity and debt schemes with debt capped at 35%: " +
                        "specified before 1 Apr 2025, not specified from then on.",
                )
            hasAny(name, DEBT_WORDS) -> MfClassification(SP, src, DEBT_NOTE)
            // A fund of funds holding one domestic equity ETF meets the
            // 90%-in-an-ETF equity-oriented test, but before 1 Apr 2025
            // the old specified test also literally caught it: guess
            // specified then, equity-oriented from 1 Apr 2025.
            hasAny(name, listOf("etf")) && hasAny(name, EQUITY_WORDS) ->
                if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) {
                    guess(SP, "Holds one Indian equity ETF: provisionally specified " +
                        "for a sale before 1 Apr 2025 (old specified test overlap).")
                } else {
                    MfClassification(EQ, src, "Holds one Indian equity ETF: " +
                        "equity-oriented under the 90%-in-an-ETF test.")
                }
            hasAny(name, listOf("passive")) && hasAny(name, EQUITY_WORDS) ->
                guess(
                    if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) SP else OT,
                    "A passive fund of funds holding several domestic equity funds: " +
                        "whether that is equity-oriented is not settled.",
                )
            hasAny(name, listOf("passive")) ->
                guess(SP, "A passive fund of funds whose name does not say whether " +
                    "it holds domestic equity or debt funds: provisionally specified.")
            hasAny(name, EQUITY_WORDS) -> MfClassification(
                if (saleDate.isBefore(TaxRulesCatalog.SPECIFIED_MF_NEW_DEFINITION_FROM)) SP else OT,
                src,
                "A fund of ordinary equity funds is not equity-oriented and holds no debt funds.",
            )
            else -> guess(SP, "The name does not say what the fund of funds holds.")
        }
    }

    /** "... 70:30" index funds mixing a share index with government bonds. */
    private fun ratioClass(name: String, saleDate: LocalDate, fromCategory: Boolean): MfClassification? {
        val match = RATIO.find(name) ?: return null
        if (!hasAny(name, listOf("g-sec", "gsec", "gilt", "bond", "debt", "sdl"))) return null
        val equity = match.groupValues[1].toInt()
        val debt = match.groupValues[2].toInt()
        if (equity + debt != 100) return null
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

    private val RATIO = Regex("""(?<!\d)(\d{2})\s*:\s*(\d{2})(?!\d)""")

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

    /** Whole-word/phrase match on the normalised text. */
    private fun hasAny(text: String, phrases: List<String>): Boolean =
        phrases.any { phrase ->
            Regex("(?<![a-z0-9])" + Regex.escape(phrase) + "(?![a-z0-9])").containsMatchIn(text)
        }

    private fun isGold(name: String): Boolean =
        hasAny(name, listOf("gold", "silver", "goldbees", "silverbees")) ||
            // Exchange tickers run words together (GOLDBEES, KOTAKSILV).
            (" " !in name && (name.contains("gold") || name.contains("silv")))

    private fun isFof(name: String): Boolean =
        hasAny(name, listOf("fund of funds", "fund of fund", "fof"))

    private fun isOverseas(name: String): Boolean = hasAny(name, OVERSEAS_WORDS)

    private val OVERSEAS_WORDS = listOf(
        "nasdaq", "s&p 500", "s&p global", "hang seng", "nyse", "fang+", "mon100",
        "mafang", "overseas", "offshore", "off-shore", "global", "international",
        "world", "emerging markets", "emerging market", "developed markets",
        "europe", "european", "asia", "asian", "asean", "china", "chinese",
        "japan", "japanese", "taiwan", "brazil", "korea", "us", "usa",
        "united states", "msci world", "msci emerging", "msci eafe", "msci acwi",
        "msci china", "msci japan",
    )

    private val OVERSEAS_EQUITY_WORDS = listOf(
        "equity", "equities", "stock", "stocks", "dividend yield", "reit", "reits",
        "real estate", "s&p 500", "nasdaq", "hang seng", "nyse", "fang+", "msci",
        "innovation", "artificial intelligence", "technology", "tech", "clean energy",
        "mining", "electric", "autonomous", "consumer", "healthcare", "index",
    )

    private val DEBT_WORDS = listOf(
        "debt", "bond", "bonds", "gilt", "gilts", "g-sec", "g-secs", "gsec", "sdl",
        "liquid", "overnight", "money market", "treasury", "t-bill", "t-bills",
        "crisil", "ibx", "fixed maturity", "fixed term", "fixed horizon", "fmp",
        "interval", "floating rate", "1d rate", "target maturity", "income plus",
        "banking and psu", "banking & psu", "corporate bond", "credit risk",
        "dynamic bond", "duration", "ultra short", "low duration",
    )

    private val EQUITY_HYBRID_WORDS = listOf(
        "arbitrage", "aggressive hybrid", "equity savings",
    )

    private val PROVISIONAL_HYBRID_WORDS = listOf(
        "balanced advantage", "dynamic asset allocation", "multi asset",
        "multi-asset", "asset allocation", "conservative hybrid",
        "retirement", "children", "childrens", "life cycle",
    )

    private val LEGACY_HYBRID = listOf(
        "blended", "mip", "monthly income", "capital protection",
        "dual advantage", "multiple yield", "balanced",
    )

    private val EQUITY_WORDS = listOf(
        "flexi cap", "flexicap", "multi cap", "multicap", "large cap", "largecap",
        "mid cap", "midcap", "small cap", "smallcap", "large & mid cap",
        "large and mid cap", "midsmall", "focused", "contra", "value",
        "dividend yield", "elss", "tax saver", "tax saving", "blue chip",
        "bluechip", "equity", "nifty", "sensex", "bse", "nse", "msci india",
        "bharat 22", "cpse", "nv20", "next 50", "junior", "momentum",
        "low volatility", "equal weight", "total market", "banking", "bank",
        "private bank", "psu bank", "pharma", "information technology", "auto",
        "infra", "infrastructure", "fmcg", "consumption", "realty", "metal",
        "financial services", "capital markets", "defence", "defense",
        "manufacturing", "energy", "healthcare", "sectoral", "thematic",
        "index fund", "index",
    )
}
