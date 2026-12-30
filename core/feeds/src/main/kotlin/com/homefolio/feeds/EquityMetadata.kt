package com.homefolio.feeds

import java.util.Locale

/**
 * Equity sector / market-cap metadata from NSE index constituent lists,
 * plus deterministic ETF classification.
 *
 * Port of Chavanni `core/feeds/equity_metadata.py`. The constituent CSVs
 * are bulk public files (same for every user): Nifty 100 → Large Cap,
 * Midcap 150 → Mid Cap, Smallcap 250 + Microcap 250 → Small Cap, and the
 * Nifty 500 list as a sector-only fallback. First non-null sector/cap
 * wins, in source order. Chavanni also falls back to niftyindices.com
 * when the NSE archive fails; that second host is not wired here (the
 * gateway pins one host per source — see the port matrix).
 *
 * Nothing persists this yet: Homefolio instruments have no sector/cap
 * columns, so the merged map feeds look-through inputs in memory once the
 * app layer fetches it. Unknown stays null, never "Unclassified" at rest.
 */
data class EquityMetadata(val sector: String?, val marketCap: String?)

data class IndexConstituent(
    val companyName: String,
    val industry: String,
    val symbol: String,
    val series: String,
    val isin: String,
)

object EquityMetadataFeed {
    /** (file name, market-cap label) in merge-priority order. */
    val INDEX_CAP_SOURCES: List<Pair<String, String?>> = listOf(
        "ind_nifty100list.csv" to "Large Cap",
        "ind_niftymidcap150list.csv" to "Mid Cap",
        "ind_niftysmallcap250list.csv" to "Small Cap",
        "ind_niftymicrocap250_list.csv" to "Small Cap",
        "ind_nifty500list.csv" to null, // sector fallback only
    )

    /** Parse an NSE/NiftyIndices constituent CSV into normalised rows. */
    fun parseIndexCsv(text: String): List<IndexConstituent> {
        // Oracle: lstrip BOM, strip, csv.DictReader. Quoted fields
        // may contain commas/newlines; duplicate normalised headers
        // keep the LAST column (dict comprehension).
        val cleaned = text.trimStart('\uFEFF').pyStrip()
        if (cleaned.isEmpty()) return emptyList()
        val records = csvRecords(cleaned)
        if (records.isEmpty() || records.first().isEmpty()) return emptyList()
        val header = records.first()
        val normFields = HashMap<String, Int>()
        for ((i, field) in header.withIndex()) {
            if (field.isEmpty()) continue
            val key = field.pyStrip().lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "_").trim('_')
            normFields[key] = i
        }
        fun get(fields: List<String>, vararg keys: String): String {
            for (k in keys) {
                val idx = normFields[k] ?: continue
                val v = fields.getOrNull(idx)
                // Oracle: a truthy raw cell wins even if it strips to
                // empty; only missing/empty falls through to next key.
                if (!v.isNullOrEmpty()) return v.pyStrip()
            }
            return ""
        }
        val out = ArrayList<IndexConstituent>()
        for (f in records.drop(1)) {
            if (f.isEmpty()) continue // DictReader skips blank lines
            val isin = get(f, "isin_code", "isin").uppercase(Locale.ROOT)
            val symbol = get(f, "symbol", "ticker", "tckrsymb").uppercase(Locale.ROOT)
            if (isin.isEmpty() && symbol.isEmpty()) continue
            out += IndexConstituent(
                companyName = get(f, "company_name", "name"),
                industry = get(f, "industry", "sector"),
                symbol = symbol,
                series = get(f, "series").uppercase(Locale.ROOT),
                isin = isin,
            )
        }
        return out
    }

    /**
     * Merge constituent lists (in [INDEX_CAP_SOURCES] order) into
     * ISIN- and symbol-keyed metadata. First non-null sector/cap wins.
     */
    fun merge(
        lists: List<Pair<List<IndexConstituent>, String?>>,
    ): Pair<Map<String, EquityMetadata>, Map<String, EquityMetadata>> {
        val byIsin = HashMap<String, EquityMetadata>()
        val bySymbol = HashMap<String, EquityMetadata>()
        fun put(map: MutableMap<String, EquityMetadata>, key: String, sector: String?, cap: String?) {
            if (key.isEmpty()) return
            val prev = map[key]
            map[key] = EquityMetadata(
                sector = prev?.sector ?: sector,
                marketCap = prev?.marketCap ?: cap,
            )
        }
        for ((rows, capLabel) in lists) {
            for (r in rows) {
                val industry = r.industry.ifEmpty { null }
                put(byIsin, r.isin, industry, capLabel)
                put(bySymbol, r.symbol, industry, capLabel)
            }
        }
        return byIsin to bySymbol
    }

    /**
     * Deterministic (sector, marketCap) for an equity-oriented ETF from
     * its name/ticker/category keywords. Caller decides equity-orientation
     * (Chavanni gates on its fund classifier); this only labels.
     */
    fun classifyEtf(name: String, ticker: String? = null, category: String? = null): EquityMetadata {
        val txt = "${ticker.orEmpty()} $name ${category.orEmpty()}".uppercase(Locale.ROOT)
        val sector = when {
            listOf("BANK", "PVTBAN", "PSUBNK", "BFSI", "FINANC").any { it in txt } ->
                "Financial Services"
            listOf(" IT ", "ITBEES", "TECH", "NIFTYIT", "DIGITAL").any { it in txt } ->
                "Information Technology"
            listOf("PHARMA", "HEALTH").any { it in txt } -> "Healthcare"
            "AUTO" in txt -> "Automobile and Auto Components"
            listOf("FMCG", "CONSUM").any { it in txt } -> "Fast Moving Consumer Goods"
            "INFRA" in txt -> "Construction"
            "METAL" in txt -> "Metals & Mining"
            listOf("ENERGY", "OIL").any { it in txt } -> "Oil, Gas & Consumable Fuels"
            "REALTY" in txt -> "Realty"
            listOf("CPSE", "PSU").any { it in txt } -> "Diversified (PSU ETF)"
            listOf("NASDAQ", "MON100", "MAFANG", "S&P", "HNGSNG", "HANGSENG", "GLOBAL", "WORLD")
                .any { it in txt } -> "Global / International Equity"
            else -> "Broad Market Index (ETF)"
        }
        val marketCap = when {
            listOf("MID", "MIDCAP", "MID150", "MOM100").any { it in txt } -> "Mid Cap"
            listOf("SMALL", "SML").any { it in txt } -> "Small Cap"
            listOf("FLEXI", "MULTI", "500").any { it in txt } -> "Multi Cap"
            else -> "Large Cap"
        }
        return EquityMetadata(sector, marketCap)
    }

    /**
     * Fill missing sector/market-cap on disclosure rows from merged
     * metadata (ISIN-keyed). Existing values are never overwritten.
     */
    fun enrichDisclosureRows(
        rows: List<MfDisclosureRow>,
        byIsin: Map<String, EquityMetadata>,
    ): List<MfDisclosureRow> = rows.map { row ->
        val meta = validIsin(row.holdingIsin)?.let { byIsin[it] } ?: return@map row
        row.copy(
            sector = row.sector?.takeIf { it.isNotBlank() } ?: meta.sector,
            marketCap = row.marketCap?.takeIf { it.isNotBlank() } ?: meta.marketCap,
        )
    }
}
