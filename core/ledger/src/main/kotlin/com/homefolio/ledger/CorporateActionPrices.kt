package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Split
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * One split/bonus as an instrument-level price-adjustment fact.
 * [factor] is the quantity multiplier (2:1 split and 1:1 bonus
 * both 2); a pre-action price per unit is divided by it.
 */
data class PriceCorporateAction(
    val instrumentId: UUID,
    val date: LocalDate,
    val isBonus: Boolean,
    val ratioNumerator: Int,
    val ratioDenominator: Int,
) {
    val factor: BigDecimal
        get() = if (isBonus) {
            BigDecimal.ONE + BigDecimal(ratioNumerator)
                .divide(BigDecimal(ratioDenominator), 12, java.math.RoundingMode.HALF_UP)
        } else {
            BigDecimal(ratioNumerator)
                .divide(BigDecimal(ratioDenominator), 12, java.math.RoundingMode.HALF_UP)
        }
}

/**
 * Days within which two same-kind, same-ratio actions on one
 * instrument are the same action recorded twice (ex-date in one
 * account, record/credit date in another, manual entry vs CAS).
 * Two genuine identical-ratio splits/bonuses inside this window
 * are not a real pattern; a genuine repeat a year later is far
 * outside it and still counts.
 */
const val CORPORATE_ACTION_DEDUP_WINDOW_DAYS: Long = 45

/**
 * Canonical split/bonus facts for price adjustment, shared by
 * latest-price adjustment and value history so the two can never
 * disagree. Chavanni keeps corporate actions as one
 * instrument-level table (`per_unit_factor`); HF records them as
 * per-account ledger events, so the same action arrives once per
 * account — and not always on the same date. Dedup is by
 * (instrument, kind, reduced ratio) clustered within
 * [CORPORATE_ACTION_DEDUP_WINDOW_DAYS] of the cluster's earliest
 * date; the canonical date is that earliest date (the ex-date:
 * a price on/after it is already post-action and must not be
 * adjusted again). Reversed and undated actions never adjust a
 * price. Kind matters: a 2:1 split and a 1:1 bonus have the
 * same factor but are different actions and both count.
 *
 * This dedups price adjustment only. Lot quantities stay
 * account-scoped in the projector: an action recorded in one
 * account scales that account's lots, so a duplicate recorded
 * twice in the SAME account on different dates would still
 * double-scale its lots — import dedup owns that, and it is a
 * classified remainder, not silently merged here.
 */
fun canonicalPriceCorporateActions(
    events: Collection<LedgerEvent>,
): Map<UUID, List<PriceCorporateAction>> {
    fun reduced(numerator: Int, denominator: Int): Pair<Int, Int> {
        var a = numerator
        var b = denominator
        while (b != 0) {
            val t = a % b
            a = b
            b = t
        }
        val gcd = if (a == 0) 1 else a
        return (numerator / gcd) to (denominator / gcd)
    }

    val raw = effectiveEventsOf(events, asOf = null).mapNotNull { event ->
        val date = event.meta.businessDate ?: return@mapNotNull null
        when (event) {
            is Split -> {
                val (num, den) = reduced(event.ratioNumerator, event.ratioDenominator)
                PriceCorporateAction(event.meta.instrumentId, date, false, num, den)
            }
            is Bonus -> {
                val (num, den) = reduced(event.ratioNumerator, event.ratioDenominator)
                PriceCorporateAction(event.meta.instrumentId, date, true, num, den)
            }
            else -> null
        }
    }
    val out = mutableMapOf<UUID, MutableList<PriceCorporateAction>>()
    val groups = raw.groupBy {
        listOf(it.instrumentId, it.isBonus, it.ratioNumerator, it.ratioDenominator)
    }
    for ((_, group) in groups) {
        val sorted = group.sortedBy { it.date }
        var anchor: PriceCorporateAction? = null
        for (action in sorted) {
            val current = anchor
            if (current == null ||
                ChronoUnit.DAYS.between(current.date, action.date) >
                CORPORATE_ACTION_DEDUP_WINDOW_DAYS
            ) {
                anchor = action
                out.getOrPut(action.instrumentId) { mutableListOf() } += action
            }
            // else: same action recorded again near the anchor date.
        }
    }
    return out.mapValues { (_, actions) -> actions.sortedBy { it.date } }
}
