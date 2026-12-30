package com.homefolio.feeds

import java.util.Locale

import java.math.BigDecimal

/**
 * What one listed mutual-fund disclosure row is.
 *
 * Port of Chavanni `core/ledger/disclosure_rows.py` (static read, Dec 2026),
 * which look-through, overlap and the single-stock list all share:
 * - Indian ISIN: `INE…`/`IN9…` with security type `01` is a share; `INE…`
 *   with `23` (InvIT) or `25` (REIT) is a trust unit; `INF…` is fund units
 *   and never a share; every other Indian ISIN is not a share.
 * - Foreign ISIN: a share unless the name/section/industry says otherwise.
 *   A mixed heading such as "Foreign Securities and /or overseas ETF" does
 *   not turn a named company into a fund.
 * - No ISIN (or a fund house's own code failing the check digit): cash-like
 *   and metal names are non-shares whatever the section; otherwise a share
 *   only when the section says equity/shares; an explicitly named
 *   debt/fund/trust row is a listed non-share; anything else is
 *   [DisclosureRowKind.UNIDENTIFIED] and its weight goes to the uncovered
 *   part, never to a company.
 * - A negative weight (payable, short position) is always a listed
 *   non-share with its sign, never a company.
 */
enum class DisclosureRowKind { SHARE, TRUST, NOT_SHARE, UNIDENTIFIED }

enum class IsinSecurityKind { SHARE, TRUST, NOT_SHARE, FOREIGN, MISSING }

private val ISIN_SHAPE = Regex("^[A-Z]{2}[A-Z0-9]{10}$")
private val CASH_LIKE = Regex(
    "\\b(?:cash|receivables?|payables?|treps|repos?|cblo|margin|" +
        "net\\s+current\\s+assets?|derivatives?|futures?)\\b",
    RegexOption.IGNORE_CASE,
)
private val NON_SHARE = Regex(
    "\\b(?:debt|bonds?|notes?|treasury|bills?|funds?|etfs?|units?|" +
        "certificates?\\s+of\\s+deposit|commercial\\s+papers?|" +
        "government\\s+securit(?:y|ies)|g-?secs?|gilts?|reits?|invits?|" +
        "gold|silver|debentures?|ncds?|margin|derivatives?|futures?|" +
        "options?|swaps?)\\b",
    RegexOption.IGNORE_CASE,
)
private val EQUITY_SECTION = Regex("\\b(?:equity|equities|shares?)\\b", RegexOption.IGNORE_CASE)

// In a foreign security's name "gold" alone proves nothing: Royal Gold is a company.
private val FOREIGN_NAME_NON_SHARE = Regex(
    "\\b(?:debt|bonds?|notes?|treasury|bills?|funds?|etfs?|etcs?|units?|" +
        "certificates?\\s+of\\s+deposit|commercial\\s+papers?|" +
        "government\\s+securit(?:y|ies)|gilts?|reits?|debentures?|margin|" +
        "derivatives?|futures|options|ishares|proshares|spdr|xtrackers|" +
        "ucits|sicav|isf|jpmorgan\\s+f-\\w+|physical\\s+(?:gold|silver)|" +
        "(?:gold|silver)\\s+(?:shares|trust|bullion))\\b",
    RegexOption.IGNORE_CASE,
)

// A name that is only metal words plus purity/size/place: "SILVER PHYSICAL -PURITY 999".
private val METAL_NAME = Regex(
    "^\\W*(?:\\([a-z]\\)\\s*)?(?:physical\\s+)?(?:gold|silver)\\b" +
        "(?=\\W*(?:$|\\d|physical|purity|bars?\\b|bullion|commodity|mini\\b|" +
        "fine?n+ess|finn?ese|etcd)|\\s*-\\s*\\w+\\W*$)",
    RegexOption.IGNORE_CASE,
)
private val REPO = Regex("\\b(?:treps|repos?|cblo|tri-?party)\\b", RegexOption.IGNORE_CASE)
private val FUND_INDUSTRY = Regex(
    "\\b(?:mutual\\s+funds?|exchange\\s+traded\\s+funds?|etfs?)\\b",
    RegexOption.IGNORE_CASE,
)
private val MIXED_SECURITIES_ETF = Regex(
    "foreign\\s+securit(?:y|ies).*etf|overseas.*foreign\\s+securities",
    RegexOption.IGNORE_CASE,
)

/** ISO 6166 check digit (Luhn over the code with letters as 10–35). */
private fun isinCheckDigitOk(code: String): Boolean {
    val digits = buildString {
        for (ch in code) append(Character.digit(ch, 36).toString())
    }
    var total = 0
    for ((pos, ch) in digits.reversed().withIndex()) {
        val n = (ch - '0') * if (pos % 2 == 0) 1 else 2
        total += n / 10 + n % 10
    }
    return total % 10 == 0
}

/**
 * The ISIN, or null when the text is not one. Fund houses put their own
 * codes in the ISIN column ("IDIA00190068" for gold bars); they look like
 * foreign ISINs but fail the check digit. Indian codes are accepted on
 * shape alone, as in Chavanni.
 */
fun validIsin(isin: String?): String? {
    val code = isin?.trim()?.uppercase(Locale.ROOT).orEmpty()
    if (!ISIN_SHAPE.matches(code)) return null
    if (!code.startsWith("IN") && !isinCheckDigitOk(code)) return null
    return code
}

/** Classify an ISIN: share | trust | not-share | foreign | missing. */
fun isinSecurityKind(isin: String?): IsinSecurityKind {
    val code = validIsin(isin) ?: return IsinSecurityKind.MISSING
    if (!code.startsWith("IN")) return IsinSecurityKind.FOREIGN
    if (code.startsWith("INF")) return IsinSecurityKind.NOT_SHARE
    val securityType = code.substring(7, 9)
    if ((code.startsWith("INE") || code.startsWith("IN9")) && securityType == "01") {
        return IsinSecurityKind.SHARE
    }
    if (code.startsWith("INE") && (securityType == "23" || securityType == "25")) {
        return IsinSecurityKind.TRUST
    }
    return IsinSecurityKind.NOT_SHARE
}

/** True for a mutual-fund/ETF unit ISIN (`INF…`). */
fun isFundIsin(isin: String?): Boolean =
    validIsin(isin)?.startsWith("INF") == true

/** Classify one listed disclosure row. See the file header for the rules. */
fun classifyListedRow(
    isin: String?,
    name: String?,
    section: String?,
    weightPct: BigDecimal? = null,
    industry: String? = null,
): DisclosureRowKind {
    if (weightPct != null && weightPct.signum() < 0) return DisclosureRowKind.NOT_SHARE
    val rowName = name.orEmpty()
    val sec = section.orEmpty()
    when (isinSecurityKind(isin)) {
        IsinSecurityKind.SHARE -> return DisclosureRowKind.SHARE
        IsinSecurityKind.TRUST -> return DisclosureRowKind.TRUST
        IsinSecurityKind.NOT_SHARE -> return DisclosureRowKind.NOT_SHARE
        IsinSecurityKind.FOREIGN, IsinSecurityKind.MISSING -> Unit
    }
    if (FUND_INDUSTRY.containsMatchIn(industry.orEmpty())) {
        return DisclosureRowKind.NOT_SHARE
    }
    if (isinSecurityKind(isin) == IsinSecurityKind.FOREIGN) {
        // One house code in ten passes the check digit by chance, so the
        // name and heading count too.
        if (FOREIGN_NAME_NON_SHARE.containsMatchIn(rowName) ||
            METAL_NAME.containsMatchIn(rowName) ||
            REPO.containsMatchIn(rowName) ||
            REPO.containsMatchIn(sec)
        ) {
            return DisclosureRowKind.NOT_SHARE
        }
        if (NON_SHARE.containsMatchIn(sec) && !EQUITY_SECTION.containsMatchIn(sec)) {
            if (!MIXED_SECURITIES_ETF.containsMatchIn(sec)) {
                return DisclosureRowKind.NOT_SHARE
            }
        }
        return DisclosureRowKind.SHARE
    }
    // No readable ISIN.
    if (CASH_LIKE.containsMatchIn(rowName) || METAL_NAME.containsMatchIn(rowName)) {
        return DisclosureRowKind.NOT_SHARE
    }
    if (EQUITY_SECTION.containsMatchIn(sec)) return DisclosureRowKind.SHARE
    if (NON_SHARE.containsMatchIn(rowName) ||
        NON_SHARE.containsMatchIn(sec) ||
        REPO.containsMatchIn(sec)
    ) {
        return DisclosureRowKind.NOT_SHARE
    }
    return DisclosureRowKind.UNIDENTIFIED
}

/**
 * One row of a fund's monthly portfolio disclosure, as published.
 * [weightPct] is percent of NAV (0–100), signed: a payable/short row keeps
 * its negative sign. [month] is `yyyy-MM`. Unknown sector/market-cap is
 * null, never "Unclassified" invented at rest (the report labels it).
 */
data class MfDisclosureRow(
    val month: String,
    val holdingIsin: String?,
    val holdingName: String,
    val weightPct: BigDecimal,
    /** Section/asset-type text from the disclosure, e.g. "Equity", "Debt". */
    val section: String = "",
    val sector: String? = null,
    val marketCap: String? = null,
    val isHedged: Boolean = false,
    val source: String = "unknown",
) {
    fun kind(): DisclosureRowKind =
        if (isHedged) {
            DisclosureRowKind.NOT_SHARE
        } else {
            classifyListedRow(holdingIsin, holdingName, section, weightPct, industry = sector)
        }
}

/**
 * Normalise a disclosure month from `yyyy-MM`, `yyyy-MM-dd`, `yyyyMM` or
 * `yyyyMMdd` to `yyyy-MM`; null when unreadable or out of range.
 * (Chavanni `mf_portfolios._normalize_month`.)
 */
fun normalizeDisclosureMonth(raw: String?): String? {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return null
    val dash = Regex("^(\\d{4})-(\\d{2})(?:-\\d{2})?$").matchEntire(s)
    val compact = Regex("^(\\d{4})(\\d{2})(?:\\d{2})?$").matchEntire(s)
    val m = dash ?: compact ?: return null
    val year = m.groupValues[1].toInt()
    val month = m.groupValues[2].toInt()
    if (year !in 1990..2100 || month !in 1..12) return null
    return String.format(Locale.ROOT, "%04d-%02d", year, month)
}

/**
 * Weights published as fractions of 1 instead of percent are scaled ×100,
 * judged on the gross size of every row so a short future cannot make a
 * percent file look like fractions. (Chavanni `mf_portfolios` import rule.)
 */
fun scaleDisclosureWeights(rows: List<MfDisclosureRow>): List<MfDisclosureRow> {
    val gross = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.weightPct.abs() }
    if (gross > BigDecimal("1.5") || rows.isEmpty()) return rows
    return rows.map { it.copy(weightPct = it.weightPct.multiply(BigDecimal(100))) }
}
