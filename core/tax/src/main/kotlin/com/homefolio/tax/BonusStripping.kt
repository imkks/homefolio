package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Bonus units still held on the sale date (credited or due). */
data class BonusLotHeld(
    val lotId: String,
    val quantity: BigDecimal,
    val existingCostTotal: BigDecimal = BigDecimal.ZERO,
)

data class BonusStrippingResult(
    val applies: Boolean,
    /** Loss ignored under s.94(8); zero when the rule does not apply. */
    val ignoredLoss: BigDecimal,
    /** Gain after ignoring the loss (zero when stripped); null if cost unknown. */
    val adjustedGain: BigDecimal?,
    /** Ignored loss added to each bonus lot's cost, by lot id. */
    val costAddedByBonusLot: Map<String, BigDecimal>,
    /** True when the rule may apply but the loss is unknown: bonus cost is unknown, never zero. */
    val bonusCostUnknown: Boolean,
    val warnings: List<String>,
)

/**
 * Bonus stripping (old s.94(8); 2025 Act s.175(9)-(10)), ported from
 * Chavanni's rule reading as a pure per-sale evaluation. The ledger
 * layer owns finding the bonus action, the lots still held after all
 * sales that day, and carrying the added cost into later sales.
 *
 * Rule: bought within 3 months before the record date, allotted bonus
 * securities/units free, originals sold within 9 months after the
 * record date while bonus ones are still held: the loss on the
 * originals is ignored and becomes cost of the bonus ones still held.
 * Units only up to FY 2021-22; securities (incl. shares) from
 * FY 2022-23. Windows are inclusive, counted from the record date
 * (ex-date fallback is the caller's, and must be said on the row).
 * A sale on/before the record date is not "after" it. Gain/loss is
 * decided to the paisa from its components (oracle
 * `match_tax_outcome`: to_paisa(sale) - to_paisa(fees) -
 * to_paisa(cost)), so a sub-paisa raw loss is break-even and never
 * stripped; the ignored loss is that paisa loss. It is spread over
 * bonus lots in proportion to quantity, paise floor on non-last
 * lots and the remainder to the last lot, in the oracle target
 * order as far as this model carries it (units, remaining cost,
 * lot id; account order / acquisition date / event type are not in
 * [BonusLotHeld]). Split/consolidation interaction is not verified
 * in Chavanni.
 * Dividend stripping (s.94(7)) is not modelled: it applies only where
 * the dividend/income is exempt, so it rarely applies today.
 */
object BonusStripping {

    fun evaluate(
        acquisitionDate: LocalDate?,
        saleDate: LocalDate,
        costTotal: BigDecimal?,
        saleConsiderationTotal: BigDecimal,
        transferExpenses: BigDecimal = BigDecimal.ZERO,
        isUnit: Boolean,
        recordDate: LocalDate,
        bonusLotsHeld: List<BonusLotHeld>,
        /** Ex-date when known: a lot bought on/after it got no bonus. */
        exDate: LocalDate? = null,
    ): BonusStrippingResult {
        val warnings = mutableListOf<String>()
        fun paisa(v: BigDecimal): BigDecimal =
            v.setScale(12, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP)
        val gain = costTotal?.let {
            paisa(saleConsiderationTotal) - paisa(transferExpenses) - paisa(it)
        }
        fun notApplied(bonusCostUnknown: Boolean = false) = BonusStrippingResult(
            applies = false, ignoredLoss = BigDecimal.ZERO,
            adjustedGain = gain, costAddedByBonusLot = emptyMap(),
            bonusCostUnknown = bonusCostUnknown, warnings = warnings,
        )

        // Oracle target order (apply_bonus_stripping_day): account
        // order, lot before pending, acquisition date, units,
        // remaining cost, lot id. This model carries only the last
        // three, so the residual paisa lands on the last lot in
        // (quantity, existing cost, lot id) order, never on
        // whichever lot the caller happened to list last.
        val heldLots = bonusLotsHeld.filter { it.quantity.signum() > 0 }
            .sortedWith(
                compareBy<BonusLotHeld> { it.quantity }
                    .thenBy { it.existingCostTotal }
                    .thenBy { it.lotId },
            )
        val bonusHeldQty = heldLots.fold(BigDecimal.ZERO) { a, l -> a + l.quantity }
        // Buy window: [record-3m, record) and before the ex-date
        // (Chavanni _in_buy_window); buying on the record date itself
        // does not receive the bonus.
        val inBuyWindow = acquisitionDate != null &&
            !acquisitionDate.isBefore(recordDate.minusMonths(3)) &&
            acquisitionDate.isBefore(recordDate) &&
            (exDate == null || acquisitionDate.isBefore(exDate))
        val inSaleWindow = saleDate.isAfter(recordDate) &&
            !saleDate.isAfter(recordDate.plusMonths(9))
        val coveredKind = isUnit || !saleDate.isBefore(LocalDate.of(2022, 4, 1))
        if (!inSaleWindow || !coveredKind || bonusHeldQty.signum() <= 0) {
            return notApplied()
        }
        if (acquisitionDate == null) {
            // Unknown purchase date: the rule may apply, so the bonus
            // cost is unknown (never zero) unless there is no loss.
            if (gain != null && gain.signum() >= 0) return notApplied()
            warnings += "Bonus stripping may apply but the purchase date is " +
                "unknown: the ignored loss and the bonus cost are unknown, never zero."
            return notApplied(bonusCostUnknown = true)
        }
        if (!inBuyWindow) return notApplied()
        if (gain == null) {
            warnings += "Bonus stripping may apply but the original cost is " +
                "unknown: the ignored loss and the bonus cost are unknown, never zero."
            return notApplied(bonusCostUnknown = true)
        }
        if (gain.signum() >= 0) return notApplied()

        val ignored = gain.negate()
        val allocations = linkedMapOf<String, BigDecimal>()
        // Chavanni apply_bonus_stripping_day allocation: in proportion
        // to units, paise FLOOR on non-last targets and the remainder
        // on the last, so shares sum to the ignored loss exactly and
        // the residual paisa lands where the oracle puts it (not
        // cumulative HALF_UP, which can differ by a paisa per lot).
        var remaining = ignored
        heldLots.forEachIndexed { index, lot ->
            val share = if (index == heldLots.lastIndex) {
                remaining
            } else {
                minOf(
                    remaining,
                    (ignored * lot.quantity)
                        .divide(bonusHeldQty, 2, RoundingMode.FLOOR),
                )
            }
            allocations[lot.lotId] = (allocations[lot.lotId] ?: BigDecimal.ZERO) + share
            remaining -= share
        }
        warnings += "Bonus stripping (s.94(8)): loss of $ignored ignored and " +
            "added to the cost of bonus units still held (not verified)."
        return BonusStrippingResult(
            applies = true, ignoredLoss = ignored,
            adjustedGain = BigDecimal.ZERO,
            costAddedByBonusLot = allocations,
            bonusCostUnknown = false, warnings = warnings,
        )
    }
}
