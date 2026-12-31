package com.homefolio.ingest

/**
 * Instrument name/kind rules ported from Chavanni
 * `ingest/instrument_names.py` and `ingest/instrument_kind.py`
 * (the parts decidable without Chavanni's disclosure/SGB tables:
 * SGB tranche lookup stays with core:tax in the app layer).
 */

enum class MappedInstrumentKind { EQUITY, ETF, MUTUAL_FUND, SGB, OTHER }

private val NAMED_BY_TICKER_KINDS = setOf(
    MappedInstrumentKind.EQUITY, MappedInstrumentKind.ETF, MappedInstrumentKind.SGB,
)

// Compared without case, spaces or punctuation, so "N/A" etc. are covered.
private val NAME_PLACEHOLDERS = setOf(
    "", "NA", "NAN", "NIL", "NONE", "NULL", "TBD", "UNKNOWN", "UNNAMED",
    "NOTAVAILABLE", "NOTAPPLICABLE", "NAMENOTAVAILABLE", "SECURITY",
    "INSTRUMENT",
)

private fun symbolKey(value: String?): String {
    var text = value?.trim()?.uppercase().orEmpty()
    for (suffix in listOf(".NS", ".BO")) text = text.removeSuffix(suffix)
    return text.replace(Regex("""[\s-]+(?:EQ|BE)$"""), "")
}

private fun isRealName(name: String, codes: Set<String>): Boolean {
    var text = symbolKey(name)
    if (text in codes || text.none { it.isLetter() }) return false
    for (code in codes) {
        if (code.length == 12) text = text.replace(code, " ") // an ISIN
    }
    return text.filter { it.isLetterOrDigit() } !in NAME_PLACEHOLDERS
}

/**
 * [incoming] when it is a real name and the stored one is only a
 * ticker or a placeholder; a stored real name is always kept.
 * [codes] are the share's tickers and ISINs.
 */
fun fullerInstrumentName(
    kind: MappedInstrumentKind,
    stored: String?,
    incoming: String?,
    codes: Collection<String?>,
): String? {
    if (kind !in NAMED_BY_TICKER_KINDS) return null
    val known = codes.map(::symbolKey).toSet() - ""
    val newName = incoming?.trim()?.replace(Regex("""\s+"""), " ").orEmpty()
    if (isRealName(stored.orEmpty(), known) || !isRealName(newName, known)) {
        return null
    }
    return newName
}

private val SGB_NAME_RE = Regex(
    """^\s*(?:sgb|sovereign\s+gold\s+bond)\b""", RegexOption.IGNORE_CASE,
)

fun looksLikeSgb(isin: String?, name: String?, ticker: String?): Boolean {
    // instrument_kind.py sgb_instrument: tranche table first (the
    // IN0020 prefix alone is any G-Sec, not an SGB).
    if (isin?.trim()?.uppercase() in SGB_TRANCHE_ISINS) return true
    if (ticker?.trim()?.uppercase()?.startsWith("SGB") == true) return true
    return SGB_NAME_RE.containsMatchIn(name.orEmpty())
}

fun looksLikeEtf(name: String?, ticker: String?): Boolean {
    val text = "${name.orEmpty()} ${ticker.orEmpty()}".uppercase()
    return Regex("""\bETF\b|EXCHANGE\s+TRADED""").containsMatchIn(text)
}

/** Indian mutual-fund ISINs start INF; other INE/IN* are securities. */
fun isFundIsin(isin: String?): Boolean =
    isin?.trim()?.uppercase()?.startsWith("INF") == true

/**
 * Kind for one mapped/broker row, with a refusal reason when the
 * file kind the user chose contradicts the row (Chavanni
 * `instrument_kind_for_row`): an SGB is not a mutual fund, an
 * ordinary fund ISIN is not a share, and vice versa. [fileKind] is
 * null for broker tradebooks (segment decides), else the mapper's
 * SHARES_ETF / MUTUAL_FUND choice.
 */
fun instrumentKindForRow(
    isin: String? = null,
    name: String? = null,
    ticker: String? = null,
    fileKind: MappedFileKind? = null,
    segment: String? = null,
    existingKind: MappedInstrumentKind? = null,
): Pair<MappedInstrumentKind?, String?> {
    val code = isin?.trim()?.uppercase()?.takeIf { it.length == 12 }
    val sgb = existingKind == MappedInstrumentKind.SGB ||
        looksLikeSgb(code, name, ticker)
    val etf = existingKind == MappedInstrumentKind.ETF || looksLikeEtf(name, ticker)

    if (fileKind == null) {
        if (segment?.trim()?.uppercase() == "MF") {
            return (if (etf) MappedInstrumentKind.ETF
            else MappedInstrumentKind.MUTUAL_FUND) to null
        }
        if (sgb) return MappedInstrumentKind.SGB to null
        if (etf) return MappedInstrumentKind.ETF to null
        return MappedInstrumentKind.EQUITY to null
    }
    if (fileKind == MappedFileKind.MUTUAL_FUND) {
        if (sgb) return null to "is a sovereign gold bond, not a mutual fund or ETF"
        if (existingKind == MappedInstrumentKind.EQUITY ||
            existingKind == MappedInstrumentKind.SGB
        ) {
            return null to "is not a mutual fund or ETF"
        }
        if (code != null && !isFundIsin(code)) {
            return null to "is not a mutual fund or ETF ISIN"
        }
        return (if (etf) MappedInstrumentKind.ETF
        else MappedInstrumentKind.MUTUAL_FUND) to null
    }
    // SHARES_ETF
    if (sgb) return MappedInstrumentKind.SGB to null
    if (code != null) {
        if (etf) return MappedInstrumentKind.ETF to null
        if (isFundIsin(code)) {
            return null to "is an ordinary mutual fund, not a share or ETF"
        }
        return MappedInstrumentKind.EQUITY to null
    }
    if (existingKind == MappedInstrumentKind.MUTUAL_FUND) {
        return null to "is an ordinary mutual fund, not a share or ETF"
    }
    return (if (etf) MappedInstrumentKind.ETF
    else MappedInstrumentKind.EQUITY) to null
}

enum class MappedFileKind { SHARES_ETF, MUTUAL_FUND }
