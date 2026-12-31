package com.homefolio.app.ui.components

import com.homefolio.model.AssetClass

/**
 * Web asset-type buckets (map §1.3, `lib/buckets.ts`):
 * All · MFs · Stocks · ETFs · NPS · Fixed/Gold. Cash/Other holdings
 * appear under All only, as on the web.
 *
 * Known gap: Homefolio's model has no ETF flag — an ETF is an
 * [AssetClass.EQUITY] instrument. Until core carries the distinction
 * (ingest knows it from the source), ETFs are recognised by "ETF" in
 * the instrument name and Stocks excludes those. That heuristic can
 * misfile an ETF whose name omits "ETF"; it is flagged here rather
 * than presented as exact.
 */
enum class AssetBucket(val label: String, val emptyLabel: String) {
    All("All assets", "holdings"),
    MutualFunds("Mutual funds", "mutual funds"),
    Stocks("Stocks", "stocks"),
    Etfs("ETFs", "ETFs"),
    Nps("NPS", "NPS"),
    FixedGold("Fixed & gold", "fixed-income or gold"),
    ;

    fun includes(assetClass: AssetClass, instrumentName: String): Boolean =
        when (this) {
            All -> true
            MutualFunds -> assetClass == AssetClass.MUTUAL_FUND
            Stocks -> assetClass == AssetClass.EQUITY && !isEtfName(instrumentName)
            Etfs -> assetClass == AssetClass.EQUITY && isEtfName(instrumentName)
            Nps -> assetClass == AssetClass.NPS
            FixedGold -> assetClass in setOf(
                AssetClass.SGB,
                AssetClass.FIXED_DEPOSIT,
                AssetClass.PPF,
                AssetClass.EPF,
            )
        }

    companion object {
        fun isEtfName(name: String): Boolean =
            Regex("""(?i)\bETF\b""").containsMatchIn(name)
    }
}
