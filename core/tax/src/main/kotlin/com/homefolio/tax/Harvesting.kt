package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class HarvestCandidate(
    val lotId: String,
    val name: String,
    val unrealisedGain: BigDecimal,
    /** Portion of the gain that fits inside remaining exemption headroom. */
    val suggestedHarvestGain: BigDecimal,
    /** Fraction of the lot to sell to realise [suggestedHarvestGain] (0-1). */
    val fractionOfLot: BigDecimal,
    /** Approximate quantity to sell, when quantity is known. */
    val suggestedQuantity: BigDecimal?,
    /** Tax on the suggested harvest inside headroom: zero by construction. */
    val estimatedTaxOnSuggestedHarvest: BigDecimal = BigDecimal.ZERO,
    val longTermSince: LocalDate,
)

data class LossHarvestCandidate(
    val lotId: String,
    val name: String,
    /** Negative unrealised gain. */
    val unrealisedLoss: BigDecimal,
    val term: Term,
    /** What this loss could offset if realised this FY. */
    val canOffset: String,
    /**
     * Upper-bound saving if the loss offsets special-rate gains at the
     * lot's own special rate; null when slab/unknown (saving depends on slab).
     */
    val maxPotentialSaving: BigDecimal?,
)

data class BecomingLongTerm(
    val lotId: String,
    val name: String,
    val longTermFrom: LocalDate,
    val daysUntilLongTerm: Long,
    val unrealisedGain: BigDecimal?,
)

data class HarvestingReport(
    val asOf: LocalDate,
    val financialYear: FiscalYear,
    val exemptionHeadroom: BigDecimal,
    val gainCandidates: List<HarvestCandidate>,
    val lossCandidates: List<LossHarvestCandidate>,
    val becomingLongTermSoon: List<BecomingLongTerm>,
    /** Lots excluded because cost/date/STT/FMV is unknown (null), with reason. */
    val excludedLotIdsWithReasons: List<Pair<String, String>>,
    val notes: List<String>,
    val disclaimer: String = TaxDisclaimer.ESTIMATE_ONLY,
    val rulesCheckedDate: LocalDate = TaxRulesCatalog.RULES_CHECKED_DATE,
)

/**
 * Tax-harvesting candidates as of a date. This identifies lots; it is not
 * a recommendation to trade. Selling and repurchasing resets cost and
 * holding period, incurs charges/STT and market risk, and the new lot's
 * gains will be short-term for 12 months. No specific Indian wash-sale
 * rule was identified in the sources checked — flagged uncertain in
 * README; verify before acting.
 */
object Harvesting {

    fun analyse(
        openLots: List<OpenLot>,
        realisedThisFy: List<RealisedLot>,
        asOf: LocalDate,
        becomingLongTermWithinDays: Long = 30,
    ): HarvestingReport {
        val fy = FiscalYear.of(asOf)
        val headroom = TaxEstimator.exemptionHeadroom(realisedThisFy, fy)
        val rules = TaxRulesCatalog.forTransferDate(asOf)

        val excluded = mutableListOf<Pair<String, String>>()
        val gainCandidates = mutableListOf<HarvestCandidate>()
        val lossCandidates = mutableListOf<LossHarvestCandidate>()
        val becoming = mutableListOf<BecomingLongTerm>()
        var headroomLeft = headroom

        // Largest unrealised gains first so headroom allocation is stable.
        val sorted = openLots.sortedByDescending { lot ->
            lot.costTotal?.let { lot.currentValueTotal - it } ?: BigDecimal.ZERO
        }

        // FIFO simulation: input order is FIFO per instrument. A later
        // lot's quantity is not directly sellable (earlier lots are
        // consumed first), so only the first lot per instrument carries a
        // suggested quantity; later candidates are lot-level only.
        val fifoFirst = HashSet<String>()
        val isFifoFirst = HashMap<String, Boolean>()
        for (lot in openLots) {
            val k = lot.isin ?: lot.name
            isFifoFirst[lot.id] = fifoFirst.add(k)
        }
        for (lot in sorted) {
            if (lot.mfClassGuessed) {
                // Term/result depends on the guessed class (Chavanni):
                // never suggested for harvesting.
                excluded += lot.id to "Fund tax class is a guess (not verified); " +
                    "left out of harvesting until the class is set."
                continue
            }
            if (lot.acquisitionDate == null || lot.costTotal == null) {
                excluded += lot.id to "Unknown " +
                    (if (lot.acquisitionDate == null) "acquisition date" else "cost") +
                    " (null): unrealised gain/term unknown, never assumed."
                continue
            }
            // Hypothetical sale today at current value, no transfer expenses.
            val hypothetical = RealisedLot(
                id = lot.id, assetClass = lot.assetClass, name = lot.name, isin = lot.isin,
                quantity = lot.quantity, acquisitionDate = lot.acquisitionDate,
                costTotal = lot.costTotal, saleDate = asOf,
                saleConsiderationTotal = lot.currentValueTotal,
                fmv31Jan2018PerUnit = lot.fmv31Jan2018PerUnit,
                sttPaidOnAcquisition = lot.sttPaidOnAcquisition,
                sttPaidOnTransfer = lot.sttPaidOnTransfer,
                fundEquityPct = lot.fundEquityPct,
                fundDebtMoneyMarketPct = lot.fundDebtMoneyMarketPct,
                fundOfFundsIntoSpecifiedPct = lot.fundOfFundsIntoSpecifiedPct,
                sgbHeldFromOriginalIssue = lot.sgbHeldFromOriginalIssue,
                sgbRedeemedAtMaturity = lot.sgbRedeemedAtMaturity,
                mfClassGuessed = lot.mfClassGuessed,
                sgbHeldInDemat = lot.sgbHeldInDemat, splitDate = lot.splitDate,
            )
            val c = GainsClassifier.classify(hypothetical)
            val gain = c.gain
            if (gain == null || c.rateKind == RateKind.UNKNOWN) {
                excluded += lot.id to (c.warnings.firstOrNull() ?: "Gain/eligibility unknown.")
                continue
            }

            if (gain.signum() < 0) {
                val canOffset = when (c.term) {
                    Term.LONG -> "long-term capital gains only"
                    else -> "short-term or long-term capital gains"
                }
                lossCandidates += LossHarvestCandidate(
                    lotId = lot.id, name = lot.name, unrealisedLoss = gain, term = c.term,
                    canOffset = canOffset,
                    maxPotentialSaving = c.specialRate?.let { gain.negate() * it },
                )
                continue
            }

            if (c.eligible112A && gain.signum() > 0 && headroomLeft.signum() > 0) {
                val suggested = minOf(gain, headroomLeft)
                val fraction = suggested.divide(gain, 6, RoundingMode.HALF_UP)
                gainCandidates += HarvestCandidate(
                    lotId = lot.id, name = lot.name, unrealisedGain = gain,
                    suggestedHarvestGain = suggested, fractionOfLot = fraction,
                    suggestedQuantity = if (isFifoFirst[lot.id] == true) lot.quantity?.let {
                        (it * fraction).setScale(4, RoundingMode.HALF_UP)
                    } else null, // lot-level only: FIFO sells earlier lots first
                    longTermSince = GainsClassifier.longTermFrom(
                        lot.splitDate ?: lot.acquisitionDate, c.longTermThresholdMonths,
                    ),
                )
                headroomLeft -= suggested
            }

            if (c.term == Term.SHORT) {
                val from = GainsClassifier.longTermFrom(
                    if (gain.signum() < 0) lot.acquisitionDate
                    else lot.splitDate ?: lot.acquisitionDate,
                    c.longTermThresholdMonths)
                val days = ChronoUnit.DAYS.between(asOf, from)
                if (days in 1..becomingLongTermWithinDays) {
                    becoming += BecomingLongTerm(lot.id, lot.name, from, days, gain)
                }
            }
        }

        return HarvestingReport(
            asOf = asOf, financialYear = fy, exemptionHeadroom = headroom,
            gainCandidates = gainCandidates,
            lossCandidates = lossCandidates.sortedBy { it.unrealisedLoss },
            becomingLongTermSoon = becoming.sortedBy { it.daysUntilLongTerm },
            excludedLotIdsWithReasons = excluded,
            notes = listOf(
                "Gain candidates use only the Rs ${headroom.toPlainString()} of new " +
                    "s.112A gain that fits inside the FY ${fy.label} exemption (limit Rs " +
                    "${TaxRulesCatalog.exemptionForFinancialYear(fy).toPlainString()}) and " +
                    "unused losses after set-off; realising more would raise tax at " +
                    "${rules.equityLtcgRate} plus cess/surcharge, or pull losses away " +
                    "from other taxed gains.",
                "Unused exemption does not carry forward to the next FY.",
                "Loss candidates save tax only if there are offsetting gains this FY or in the " +
                    "next 8 years, and carry-forward needs a return filed by the due date.",
                "Suggested quantities are FIFO-simulated: only the first lot of an " +
                    "instrument can be sold directly; later lots are lot-level figures.",
                "Repurchase resets holding period and cost; charges, STT and price movement apply.",
            ),
        )
    }
}
