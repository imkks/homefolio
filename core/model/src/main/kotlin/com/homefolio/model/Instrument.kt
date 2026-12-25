package com.homefolio.model

import java.util.UUID

enum class AssetClass {
    MUTUAL_FUND, EQUITY, SGB, EPF, PPF, NPS, FIXED_DEPOSIT, CASH, OTHER
}

/**
 * A holdable instrument. Identity across imports is by [isin] when present,
 * otherwise by ([assetClass], [schemeCode]/[symbol]) — ingest owns that matching;
 * the model only carries the identifiers.
 */
data class Instrument(
    val id: UUID = UUID.randomUUID(),
    val assetClass: AssetClass,
    val name: String,
    val isin: String? = null,
    /** AMC/RTA scheme code for mutual funds. */
    val schemeCode: String? = null,
    /** Exchange symbol for equity/SGB, e.g. "RELIANCE", "SGBFEB32". */
    val symbol: String? = null,
    val currency: String = Money.INR,
) {
    init {
        require(name.isNotBlank()) { "name must not be blank" }
        require(isin == null || ISIN.matches(isin)) { "invalid ISIN: $isin" }
    }

    companion object {
        private val ISIN = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")
    }
}
