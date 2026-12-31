package com.homefolio.feeds

import java.time.LocalDate
import java.util.Locale

/**
 * ISIN recognition from bulk registries, in Chavanni's resolution order.
 *
 * Chavanni recognises an ISIN through, in order:
 * 1. MF scheme registry — `mf_portfolios.py` scheme_isins / schemes
 *    (ISIN -> scheme, with its AMFI code), then AMFI NAVAll ISIN match
 *    (`amfi.py`, already in PriceRefresh);
 * 2. NSE bhavcopy membership — `nse_bhavcopy.py`
 *    `record_nse_bhavcopy_membership` (nse_bhavcopy_isins: ISIN ->
 *    symbol/series, latest file wins, older files never overwrite);
 * 3. BSE scrip registry — `bse_bhavcopy.py` `_upsert_bse_registry`
 *    (bse_scrip_registry: scrip -> ISIN/symbol/name, first/last seen);
 * 4. NSE index constituents — `equity_metadata.py` (ISIN/symbol ->
 *    sector/market cap), NSE archive then niftyindices fallback.
 *
 * Homefolio persists all four into one local `isin_registry` table
 * (DB v7) so recognition works offline after a sync. This file is the
 * pure merge/recognition logic; the app layer owns Room.
 */

enum class RegistryKind { MF_SCHEME, EQUITY }

enum class RegistrySource(val priority: Int) {
    /** india-mutual-funds-info scheme_isins/schemes. */
    INDIA_MF_INFO(0),

    /** AMFI NAVAll ISIN columns (existing price-refresh match). */
    AMFI_NAV(1),

    /** Latest NSE bhavcopy membership snapshot. */
    NSE_BHAVCOPY(2),

    /** BSE scrip registry observations. */
    BSE_BHAVCOPY(3),

    /** Index constituents (NSE archive / niftyindices fallback). */
    EQUITY_METADATA(4),
}

/** One persisted ISIN registry row. Unknown fields stay null. */
data class IsinRegistryEntry(
    val isin: String,
    val kind: RegistryKind,
    val name: String? = null,
    val amfiCode: String? = null,
    val symbol: String? = null,
    /** "NSE" / "BSE" when an exchange file proved [symbol]. */
    val exchange: String? = null,
    val sector: String? = null,
    val marketCap: String? = null,
    val scripCode: String? = null,
    val series: String? = null,
    val source: RegistrySource,
    /** BSE scrip-registry observation window, when known. */
    val firstSeen: LocalDate? = null,
    val lastSeen: LocalDate? = null,
)

/**
 * Merge registry observations for one ISIN: higher-priority source wins
 * per field, lower sources only fill gaps (first-non-null in Chavanni
 * order). Kind follows the highest-priority observation. This is what
 * lets an equity known only to BSE keep its BSE symbol while gaining
 * sector/cap from index constituents, and a fund keep its AMFI code
 * from the portfolio archive.
 */
fun mergeRegistryEntries(entries: List<IsinRegistryEntry>): IsinRegistryEntry? {
    if (entries.isEmpty()) return null
    val ordered = entries.sortedBy { it.source.priority }
    val first = ordered.first()
    fun <T> pick(field: (IsinRegistryEntry) -> T?): T? =
        ordered.firstNotNullOfOrNull { field(it)?.takeIf { v ->
            v !is String || v.isNotBlank()
        } }
    return IsinRegistryEntry(
        isin = first.isin.uppercase(Locale.ROOT),
        kind = first.kind,
        name = pick { it.name },
        amfiCode = pick { it.amfiCode },
        symbol = pick { it.symbol },
        exchange = pick { it.exchange },
        sector = pick { it.sector },
        marketCap = pick { it.marketCap },
        scripCode = pick { it.scripCode },
        series = pick { it.series },
        source = first.source,
        // Observation window widens, never shrinks, on merge.
        firstSeen = entries.mapNotNull { it.firstSeen }.minOrNull(),
        lastSeen = entries.mapNotNull { it.lastSeen }.maxOrNull(),
    )
}

/** What recognition can prove about one stored instrument. */
data class RecognizedInstrument(
    val isin: String,
    val kind: RegistryKind,
    val name: String?,
    val amfiCode: String?,
    val symbol: String?,
    val exchange: String?,
    val sector: String?,
    val marketCap: String?,
    val source: RegistrySource,
)

/**
 * Resolve [isin] against registry entries (any mix of sources for that
 * ISIN). Null = truly unknown: the row stays needs-review, honestly.
 */
fun recognizeIsin(
    isin: String?,
    entries: List<IsinRegistryEntry>,
): RecognizedInstrument? {
    val code = validIsin(isin) ?: return null
    val merged = mergeRegistryEntries(
        entries.filter { it.isin.equals(code, ignoreCase = true) },
    ) ?: return null
    return RecognizedInstrument(
        isin = code,
        kind = merged.kind,
        name = merged.name,
        amfiCode = merged.amfiCode,
        symbol = merged.symbol,
        exchange = merged.exchange,
        sector = merged.sector,
        marketCap = merged.marketCap,
        source = merged.source,
    )
}

/**
 * The stored-instrument shape recognition backfills. Mirrors the
 * persisted form of an unmatched import: StatementIdentityResolver plans
 * an instrument even for an unknown ISIN (name = statement name or the
 * ISIN itself, class guessed from source/ISIN prefix, no scheme code /
 * symbol proof), and needs-review rows that were skipped leave exactly
 * such an instrument behind when their sibling rows committed.
 */
data class InstrumentIdentity(
    val key: String,
    val isin: String?,
    val name: String,
    /** AssetClass name: MUTUAL_FUND / EQUITY / SGB / OTHER / ... */
    val assetClass: String,
    val schemeCode: String? = null,
    val symbol: String? = null,
    val symbolExchange: String? = null,
    val sector: String? = null,
    val marketCap: String? = null,
)

/** Fields recognition proved and the instrument was missing. */
data class IdentityBackfill(
    val key: String,
    val name: String? = null,
    val assetClass: String? = null,
    val schemeCode: String? = null,
    val symbol: String? = null,
    val symbolExchange: String? = null,
    val sector: String? = null,
    val marketCap: String? = null,
) {
    val isEmpty: Boolean
        get() = name == null && assetClass == null && schemeCode == null &&
            symbol == null && sector == null && marketCap == null
}

/** True when [identity] still lacks what a registry could prove. */
fun needsRecognition(identity: InstrumentIdentity): Boolean {
    if (validIsin(identity.isin) == null) return false
    val placeholderName = identity.name.isBlank() ||
        identity.name.equals(identity.isin, ignoreCase = true) ||
        identity.name.equals("Unknown instrument", ignoreCase = true)
    return placeholderName ||
        identity.assetClass == "OTHER" ||
        (identity.isin!!.uppercase(Locale.ROOT).startsWith("INF") &&
            identity.schemeCode.isNullOrBlank()) ||
        (!identity.isin.uppercase(Locale.ROOT).startsWith("INF") &&
            identity.symbol.isNullOrBlank())
    // Blank sector/market-cap alone does NOT make an instrument
    // "needs recognition": most recognised shares have no cap
    // label, and counting them inflated still-unknown forever.
    // Sector/cap fill via the equity-metadata pass instead.
}

/**
 * Backfill plan for one instrument: only missing fields are filled, a
 * saved name/symbol/code is never overwritten (Chavanni COALESCE rules:
 * ticker = COALESCE(ticker, symbol); sector/cap fill only when empty).
 * Asset class only moves out of OTHER. Null = nothing proved.
 */
fun identityBackfill(
    identity: InstrumentIdentity,
    recognized: RecognizedInstrument?,
): IdentityBackfill? {
    if (recognized == null) return null
    val placeholderName = identity.name.isBlank() ||
        identity.name.equals(identity.isin, ignoreCase = true) ||
        identity.name.equals("Unknown instrument", ignoreCase = true)
    val backfill = IdentityBackfill(
        key = identity.key,
        name = recognized.name?.takeIf { placeholderName && it.isNotBlank() },
        assetClass = when {
            identity.assetClass != "OTHER" -> null
            recognized.kind == RegistryKind.MF_SCHEME -> "MUTUAL_FUND"
            else -> "EQUITY"
        },
        schemeCode = recognized.amfiCode
            ?.takeIf { identity.schemeCode.isNullOrBlank() },
        symbol = recognized.symbol
            ?.takeIf { identity.symbol.isNullOrBlank() },
        symbolExchange = recognized.exchange
            ?.takeIf { identity.symbol.isNullOrBlank() },
        sector = recognized.sector
            ?.takeIf { identity.sector.isNullOrBlank() },
        marketCap = recognized.marketCap
            ?.takeIf { identity.marketCap.isNullOrBlank() },
    )
    return backfill.takeIf { !it.isEmpty }
}

/** Before/after recognition counts for one backfill pass. */
data class RecognitionReport(
    val considered: Int,
    val recognizedBefore: Int,
    val recognizedAfter: Int,
    val backfills: List<IdentityBackfill>,
) {
    val stillUnknown: Int get() = considered - recognizedAfter
}

/**
 * Re-recognise stored instruments against the registry (the after-sync
 * backfill): instruments that needed recognition and now resolve get a
 * backfill; the rest stay exactly as they were. No re-import involved.
 */
fun reRecognize(
    identities: List<InstrumentIdentity>,
    registryByIsin: Map<String, List<IsinRegistryEntry>>,
): RecognitionReport {
    val considered = identities.filter { validIsin(it.isin) != null }
    val needing = considered.filter { needsRecognition(it) }
    val backfills = ArrayList<IdentityBackfill>()
    var recognizedAfter = considered.size - needing.size
    for (identity in needing) {
        val recognized = recognizeIsin(
            identity.isin,
            registryByIsin[identity.isin!!.uppercase(Locale.ROOT)].orEmpty(),
        )
        val backfill = identityBackfill(identity, recognized)
        if (recognized != null) {
            recognizedAfter++
            if (backfill != null) backfills += backfill
        }
    }
    return RecognitionReport(
        considered = considered.size,
        recognizedBefore = considered.size - needing.size,
        recognizedAfter = recognizedAfter,
        backfills = backfills,
    )
}
