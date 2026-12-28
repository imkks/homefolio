package com.homefolio.feeds

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Clean corporate-action ratio matchers, shared by BSE price inference and
 * reconcile hints. Port of Chavanni `core/feeds/ca_ratios.py`.
 *
 * Same-ISIN price ratios sit strictly outside the ±20% daily circuit
 * limits so ordinary market moves never trigger an inferred split/bonus.
 * Smaller ratios (5:4, 4:3) are allowed only when corroborated by a new
 * ISIN on the same scrip, at a tighter tolerance that keeps them disjoint.
 * These matchers only *hint*; recording a corporate action stays a user
 * decision (the proposal queue is not ported — see the port matrix).
 */
data class CleanRatioMatch(
    val num: Int,
    val den: Int,
    val multiplier: BigDecimal,
    val label: String,
    val relativeError: BigDecimal,
) {
    val isForward: Boolean get() = num > den

    /** Equivalent bonus ratio (new:held) when multiplier > 1, else null. */
    val bonusRatio: Pair<Int, Int>? get() = if (num > den) (num - den) to den else null
}

object CaRatios {
    private val PRICE_INFERENCE_RATIOS = listOf(
        3 to 2, 2 to 1, 5 to 2, 3 to 1, 4 to 1, 5 to 1, 10 to 1, 20 to 1,
        1 to 2, 1 to 5, 1 to 10,
    )
    private val CORROBORATED_SMALL_RATIOS = listOf(5 to 4, 4 to 3)
    private val PRICE_INFERENCE_TOLERANCE = BigDecimal("0.06")
    private val CORROBORATED_SMALL_TOLERANCE = BigDecimal("0.03")
    private val MIN_PREV_CLOSE = BigDecimal("1.00")
    private val MIN_CLOSE_PRICE = BigDecimal("0.50")

    private val UNIT_HINT_RATIOS = listOf(
        11 to 10, 6 to 5, 5 to 4, 4 to 3, 3 to 2, 2 to 1, 5 to 2, 3 to 1,
        4 to 1, 5 to 1, 10 to 1, 20 to 1,
        1 to 2, 1 to 3, 1 to 4, 1 to 5, 1 to 10, 2 to 3, 2 to 5, 3 to 4, 4 to 5,
    )
    private val UNIT_HINT_TOLERANCE = BigDecimal("0.005")

    private fun ratio(num: Int, den: Int): BigDecimal =
        BigDecimal(num).divide(BigDecimal(den), 12, RoundingMode.HALF_UP)

    private fun relError(observed: BigDecimal, mult: BigDecimal): BigDecimal =
        (observed - mult).abs().divide(mult, 12, RoundingMode.HALF_UP)

    /**
     * Match an overnight `prevClose / closePrice` jump to a clean ratio.
     * Null when prices are below the floor, outside tolerance, or ambiguous
     * between two ratios.
     */
    fun matchPriceRatio(
        prevClose: BigDecimal?,
        closePrice: BigDecimal?,
        corroboratedNewIsin: Boolean = false,
    ): CleanRatioMatch? {
        if (prevClose == null || closePrice == null) return null
        if (prevClose < MIN_PREV_CLOSE || closePrice < MIN_CLOSE_PRICE) return null
        val observed = prevClose.divide(closePrice, 12, RoundingMode.HALF_UP)
        if (observed.signum() <= 0) return null
        val candidates = PRICE_INFERENCE_RATIOS.map { it to PRICE_INFERENCE_TOLERANCE } +
            if (corroboratedNewIsin) {
                CORROBORATED_SMALL_RATIOS.map { it to CORROBORATED_SMALL_TOLERANCE }
            } else {
                emptyList()
            }
        val matches = candidates.mapNotNull { (nd, tol) ->
            val (num, den) = nd
            val mult = ratio(num, den)
            val err = relError(observed, mult)
            if (err <= tol) CleanRatioMatch(num, den, mult, "$num:$den", err) else null
        }
        return matches.singleOrNull()
    }

    /** Match `reportedUnits / computedUnits` against clean unit ratios (0.5%). */
    fun matchCleanUnitRatio(
        reportedUnits: BigDecimal,
        computedUnits: BigDecimal,
    ): CleanRatioMatch? {
        if (reportedUnits.signum() <= 0 || computedUnits.signum() <= 0) return null
        val observed = reportedUnits.divide(computedUnits, 12, RoundingMode.HALF_UP)
        return UNIT_HINT_RATIOS.mapNotNull { (num, den) ->
            val mult = ratio(num, den)
            val err = relError(observed, mult)
            if (err <= UNIT_HINT_TOLERANCE) {
                CleanRatioMatch(num, den, mult, "$num:$den", err)
            } else {
                null
            }
        }.minByOrNull { it.relativeError }
    }

    private fun plainDecimal(v: BigDecimal): String =
        v.stripTrailingZeros().toPlainString().ifEmpty { "0" }

    private fun formatMultiplier(num: Int, den: Int): String = when {
        den == 1 -> "$num×"
        num == 1 -> "1/$den×"
        else -> "$num/$den×"
    }

    /** Human-readable, read-only reconcile hint for a unit-ratio mismatch. */
    fun formatReconcileRatioHint(
        reportedUnits: BigDecimal,
        computedUnits: BigDecimal,
        match: CleanRatioMatch,
    ): String {
        val actionDesc = if (match.isForward) {
            "a ${match.num}:${match.den} split or ${match.num - match.den}:${match.den} bonus"
        } else {
            "a ${match.num}:${match.den} consolidation (reverse split)"
        }
        return "Statement units are ${formatMultiplier(match.num, match.den)} ledger " +
            "units (${plainDecimal(reportedUnits)} vs ${plainDecimal(computedUnits)}) — " +
            "matches $actionDesc. Check Corporate Actions on this holding."
    }
}
