package com.homefolio.app.feature.datahealth

import com.homefolio.app.data.mapper.TaxOverride
import com.homefolio.app.data.model.PortfolioData
import com.homefolio.model.AssetClass
import com.homefolio.model.Instrument
import com.homefolio.model.PanScope
import com.homefolio.tax.MfTaxClassifier
import java.time.LocalDate
import java.util.UUID
import com.homefolio.tax.AssetClass as TaxAssetClass

/**
 * In-page instrument questions (Chavanni DataHealth batch
 * answers: one question per instrument, toggle answers, bulk
 * set-all, one Save). Chavanni asks listing/foreign-kind for
 * its foreign vertical; Homefolio has no foreign instruments,
 * so the two questions that are real here are the ones its
 * own model leaves open:
 *
 * 1. Fund tax class — a mutual fund whose class neither a
 *    user override nor its AMFI category settles. The answer
 *    is stored as the same [TaxOverride] the holding Tax
 *    section writes, so tax uses it everywhere.
 * 2. Instrument kind — an open holding recorded as
 *    [AssetClass.OTHER]: company share, ETF, or mutual fund?
 *    The answer updates the instrument's asset class, which
 *    is what buckets, price matching and tax read. An ETF is
 *    exchange-traded, so it takes [AssetClass.EQUITY] — the
 *    same class import gives an "etf" kind hint — never
 *    [AssetClass.MUTUAL_FUND], which would route it into
 *    fund NAV/tax-class handling.
 *
 * Pure builders: the screen owns selection state, the state
 * holder persists answers. Nothing is answered by default.
 */
object InstrumentQuestions {

    enum class TaxClassAnswer(
        val label: String,
        val taxAssetClass: TaxAssetClass,
    ) {
        EQUITY_ORIENTED("Equity-oriented", TaxAssetClass.EQUITY_MF),
        SPECIFIED("Specified (mostly debt)", TaxAssetClass.DEBT_MF_SPECIFIED),
        OTHER("Other fund", TaxAssetClass.MF_OTHER),
    }

    enum class KindAnswer(
        val label: String,
        val assetClass: AssetClass,
    ) {
        COMPANY_SHARE("Company share", AssetClass.EQUITY),
        ETF("ETF", AssetClass.EQUITY),
        MUTUAL_FUND("Mutual fund", AssetClass.MUTUAL_FUND),
    }

    data class TaxClassQuestion(
        val instrument: Instrument,
        /** What the name/category guess currently says, in words. */
        val currentGuessNote: String,
    )

    data class KindQuestion(val instrument: Instrument)

    /**
     * Open mutual funds in scope whose tax class is not
     * settled: no user override class, and the AMFI category
     * (when known) does not settle it either — a name
     * heuristic or conservative guess is exactly what the
     * question exists to replace. Deduped by instrument.
     */
    fun taxClassQuestions(
        data: PortfolioData,
        scope: PanScope,
        asOf: LocalDate,
        taxOverrides: Map<String, TaxOverride>,
    ): List<TaxClassQuestion> {
        val openIds = openInstrumentIds(data, scope, asOf)
        return data.instruments
            .filter { it.id in openIds }
            .filter { it.assetClass == AssetClass.MUTUAL_FUND }
            .filter {
                taxOverrides[TaxOverride.keyFor(it)]?.taxAssetClass == null
            }
            .mapNotNull { instrument ->
                val classified = MfTaxClassifier.classify(
                    instrument.name,
                    data.amfiCategories[instrument.id],
                    asOf,
                )
                if (!classified.isGuess) {
                    null
                } else {
                    TaxClassQuestion(
                        instrument = instrument,
                        currentGuessNote = classified.note,
                    )
                }
            }
            .sortedBy { it.instrument.name.lowercase() }
    }

    /**
     * Instruments whose tax class needs no question: user
     * override present, or AMFI category settles it. Quality's
     * "Fund tax class not confirmed" group uses this so the
     * group and the questions never disagree.
     */
    fun settledTaxClassInstrumentIds(
        data: PortfolioData,
        asOf: LocalDate,
        taxOverrides: Map<String, TaxOverride>,
    ): Set<UUID> = data.instruments
        .filter { it.assetClass == AssetClass.MUTUAL_FUND }
        .filter { instrument ->
            taxOverrides[TaxOverride.keyFor(instrument)]
                ?.taxAssetClass != null ||
                !MfTaxClassifier.classify(
                    instrument.name,
                    data.amfiCategories[instrument.id],
                    asOf,
                ).isGuess
        }
        .map { it.id }
        .toSet()

    /** Open holdings recorded as OTHER: kind not known. */
    fun kindQuestions(
        data: PortfolioData,
        scope: PanScope,
        asOf: LocalDate,
    ): List<KindQuestion> {
        val openIds = openInstrumentIds(data, scope, asOf)
        return data.instruments
            .filter { it.id in openIds }
            .filter { it.assetClass == AssetClass.OTHER }
            .map { KindQuestion(it) }
            .sortedBy { it.instrument.name.lowercase() }
    }

    private fun openInstrumentIds(
        data: PortfolioData,
        scope: PanScope,
        asOf: LocalDate,
    ): Set<UUID> = runCatching {
        com.homefolio.ledger.HoldingsProjector.project(
            data.events,
            asOf = asOf,
            scope = scope,
            context = data.projectionContext(),
        ).holdings.map { it.key.instrumentId }.toSet()
    }.getOrDefault(emptySet())
}
