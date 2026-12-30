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

    // Strict official NSE purpose parser (ca_ratios.py parse_nse_purpose,
    // zero silent guessing). Ratios are reduced fraction strings, as the
    // oracle stores them; no magnitude cap (Fraction has none).
    private val BONUS_RATIO_RE = Regex(
        """\bBONUS\s*(\d+)\s*:\s*(\d+)\b""", RegexOption.IGNORE_CASE,
    )
    private val FV_SPLIT_RE = Regex(
        """\b(?:FV\s*SPLT|(?:FACE\s+VALUE\s+SPLIT(?:\s*\(SUB-?DIVISION\))?|SUB[-\s]?DIVISION|""" +
            """CONSOLIDATION)\b)""" +
            """.*?(?:FRM|FROM)\s*(?:RS\.?|RE\.?|INR)?\s*(\d+(?:\.\d+)?)\s*/?-?""" +
            """(?:\s*(?:PER\s+SHARE|EACH))?\s*TO\s*(?:RS\.?|RE\.?|INR)?\s*(\d+(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CONSOLIDATION_RE = Regex(
        """\bCNSLDATN\s*(?:FRM|FROM)?\s*(?:RS|RE)\.?\s*(\d+(?:\.\d+)?)\s*/?-?""" +
            """\s*TO\s*(?:RS|RE)\.?\s*(\d+(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )

    data class ParsedNsePurpose(
        val splitRatio: Pair<String, String>? = null,
        val bonusRatio: Pair<String, String>? = null,
        val unparseable: Boolean = false,
    )

    private fun reduceRatio(numVal: BigDecimal, denVal: BigDecimal): Pair<String, String>? {
        if (numVal.signum() <= 0 || denVal.signum() <= 0 ||
            numVal.compareTo(denVal) == 0
        ) {
            return null
        }
        val scale = maxOf(numVal.scale(), denVal.scale(), 0)
        var n = numVal.movePointRight(scale).toBigInteger()
        var d = denVal.movePointRight(scale).toBigInteger()
        val gcd = n.gcd(d)
        n /= gcd
        d /= gcd
        return n.toString() to d.toString()
    }

    /** Strictly parse official split/bonus ratios for [eventCategory]. */
    fun parseNsePurpose(purpose: String, eventCategory: String): ParsedNsePurpose {
        val text = purpose.pyCollapseWhitespace()
        var splitRatio: Pair<String, String>? = null
        var bonusRatio: Pair<String, String>? = null

        BONUS_RATIO_RE.find(text)?.let { m ->
            val bNum = BigDecimal(m.groupValues[1])
            val bDen = BigDecimal(m.groupValues[2])
            if (bNum.signum() > 0 && bDen.signum() > 0) {
                // Oracle: Fraction(b_num)/Fraction(b_den), equal kept 1:1.
                bonusRatio = if (bNum.compareTo(bDen) == 0) {
                    "1" to "1"
                } else {
                    reduceRatio(bNum, bDen)
                }
            }
        }
        val sm = FV_SPLIT_RE.find(text) ?: CONSOLIDATION_RE.find(text)
        if (sm != null) {
            val oldFv = BigDecimal(sm.groupValues[1])
            val newFv = BigDecimal(sm.groupValues[2])
            splitRatio = reduceRatio(oldFv, newFv)
            if (newFv <= oldFv &&
                Regex("CNSLDATN|CONSOLIDATION", RegexOption.IGNORE_CASE)
                    .containsMatchIn(text)
            ) {
                // A consolidation can't lower the face value; don't guess.
                splitRatio = null
            }
        }
        return when (eventCategory) {
            "split_and_bonus" ->
                if (splitRatio == null || bonusRatio == null) {
                    ParsedNsePurpose(splitRatio, bonusRatio, unparseable = true)
                } else {
                    ParsedNsePurpose(splitRatio, bonusRatio)
                }
            "split" ->
                if (splitRatio == null) {
                    ParsedNsePurpose(unparseable = true)
                } else {
                    ParsedNsePurpose(splitRatio = splitRatio)
                }
            "bonus" ->
                if (bonusRatio == null) {
                    ParsedNsePurpose(unparseable = true)
                } else {
                    ParsedNsePurpose(bonusRatio = bonusRatio)
                }
            else -> ParsedNsePurpose(unparseable = true)
        }
    }
}
