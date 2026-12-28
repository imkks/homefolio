package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow

/**
 * A dated external cash flow. Sign convention: money leaving the investor
 * (purchases) is negative; money returning (sales, dividends, terminal value)
 * is positive. Amounts are BigDecimal; only the solved rate is a Double
 * (a rate is not money).
 */
data class CashFlow(val date: LocalDate, val amount: BigDecimal)

sealed interface XirrResult {
    /**
     * [rate] as a fraction, e.g. 0.12 = 12%. [annualised] is false when
     * the span is under a year: [rate] is then the simple (non-annualised)
     * return, matching Chavanni — annualising a few days of movement
     * fabricates absurd percentages. Callers must label it accordingly.
     * [multiRootWarning] flags sign-changing flow streams with more than
     * one root; the root closest to 12% is reported (Chavanni semantics).
     */
    data class Success(
        val rate: Double,
        val annualised: Boolean = true,
        val multiRootWarning: Boolean = false,
    ) : XirrResult
    data class NoSolution(val reason: String) : XirrResult
}

object Xirr {
    /**
     * XIRR with ACT/365 day count from the earliest flow. Spans under
     * 365 days return the simple return with `annualised = false`
     * instead of an annualised figure. Longer spans: bracket scan +
     * bisection collects every root on the grid, Newton–Raphson from
     * [guess] adds any root the coarse grid missed, and the root
     * closest to 12% wins — never a fabricated 0, and never whichever
     * root Newton happened to fall into on a multi-root stream.
     * Amounts are scaled by the largest flow before Double conversion,
     * so very large/small BigDecimal amounts cannot overflow to
     * Infinity/zero and silently break the solver.
     */
    fun calculate(flows: List<CashFlow>, guess: Double = 0.1): XirrResult {
        if (flows.size < 2) return XirrResult.NoSolution("need at least two cash flows")
        val combined = flows.groupBy { it.date }
            .map { (date, sameDay) -> CashFlow(date, sameDay.fold(BigDecimal.ZERO) { a, f -> a + f.amount }) }
            .filter { it.amount.signum() != 0 }
            .sortedBy { it.date }
        if (combined.size < 2) return XirrResult.NoSolution("all cash flows fall on one date")
        if (combined.none { it.amount.signum() > 0 } || combined.none { it.amount.signum() < 0 }) {
            return XirrResult.NoSolution("cash flows must contain both signs")
        }
        val signs = combined.map { if (it.amount.signum() > 0) 1 else -1 }
        val signChanges = (1 until signs.size).count { signs[it] != signs[it - 1] }
        val spanDays = ChronoUnit.DAYS.between(combined.first().date, combined.last().date)
        if (spanDays < 365) {
            val invested = combined.filter { it.amount.signum() < 0 }
                .fold(BigDecimal.ZERO) { a, f -> a - f.amount }
            val returned = combined.filter { it.amount.signum() > 0 }
                .fold(BigDecimal.ZERO) { a, f -> a + f.amount }
            if (invested.signum() <= 0) {
                return XirrResult.NoSolution("no invested amount in period")
            }
            val simple = (returned - invested)
                .divide(invested, 12, RoundingMode.HALF_UP).toDouble()
            if (!simple.isFinite()) return XirrResult.NoSolution("return is not finite")
            return XirrResult.Success(
                rate = simple,
                annualised = false,
                multiRootWarning = signChanges > 1,
            )
        }
        val start = combined.first().date
        val years = combined.map { ChronoUnit.DAYS.between(start, it.date).toDouble() / 365.0 }
        val scale = combined.maxOf { it.amount.abs() }
        val amounts = combined.map {
            it.amount.divide(scale, 15, RoundingMode.HALF_UP).toDouble()
        }

        fun npv(rate: Double): Double =
            amounts.indices.sumOf { amounts[it] / (1.0 + rate).pow(years[it]) }

        fun dNpv(rate: Double): Double =
            amounts.indices.sumOf { -years[it] * amounts[it] / (1.0 + rate).pow(years[it] + 1.0) }

        val roots = mutableListOf<Double>()

        // Bracket scan + bisection: finds every root the grid separates.
        val grid = listOf(
            -0.9999, -0.99, -0.9, -0.75, -0.5, -0.25, 0.0, 0.1, 0.25, 0.5,
            1.0, 2.0, 5.0, 10.0, 100.0, 1000.0,
        )
        var lo: Double? = null
        var loValue = 0.0
        for (candidate in grid) {
            val value = npv(candidate)
            if (!value.isFinite()) {
                lo = null
                continue
            }
            if (value == 0.0) roots += candidate
            if (lo != null && loValue != 0.0 && (value < 0) != (loValue < 0)) {
                var a: Double = lo
                var b: Double = candidate
                var fa = loValue
                var root: Double? = null
                repeat(200) {
                    if (root != null) return@repeat
                    val mid = (a + b) / 2.0
                    val fm = npv(mid)
                    if (!fm.isFinite()) return@repeat
                    if (abs(fm) < 1e-12 || (b - a) < 1e-12) {
                        root = mid
                    } else if ((fm < 0) == (fa < 0)) {
                        a = mid; fa = fm
                    } else {
                        b = mid
                    }
                }
                roots += root ?: (a + b) / 2.0
            }
            lo = candidate
            loValue = value
        }

        // Newton–Raphson from the guess: catches roots inside one grid
        // cell (sign same at both ends) and roots beyond the grid.
        var rate = if (guess.isFinite()) guess.coerceIn(-0.99, 10.0) else 0.1
        var newtonRoot: Double? = null
        repeat(100) {
            if (newtonRoot != null) return@repeat
            val value = npv(rate)
            if (!value.isFinite()) return@repeat
            if (abs(value) < 1e-12) {
                newtonRoot = rate
                return@repeat
            }
            val derivative = dNpv(rate)
            if (derivative == 0.0 || !derivative.isFinite()) return@repeat
            val next = rate - value / derivative
            if (!next.isFinite() || next <= -1.0) return@repeat
            if (abs(next - rate) < 1e-12) {
                if (abs(npv(next)) < 1e-9) newtonRoot = next
                return@repeat
            }
            rate = next
        }
        if (newtonRoot == null && abs(npv(rate)) < 1e-9) newtonRoot = rate
        newtonRoot?.let { roots += it }

        val distinct = roots.filter { it.isFinite() && it > -1.0 }
            .sorted()
            .fold(mutableListOf<Double>()) { acc, root ->
                if (acc.none { abs(it - root) < 1e-7 }) acc += root
                acc
            }
        if (distinct.isEmpty()) {
            return XirrResult.NoSolution("no sign-changing bracket found")
        }
        val best = distinct.minByOrNull { abs(it - 0.12) }!!
        return XirrResult.Success(
            rate = best,
            annualised = true,
            multiRootWarning = distinct.size > 1 || signChanges > 1,
        )
    }

    /** Convenience: rate or null when unsolvable. See [Success.annualised]. */
    fun rateOrNull(flows: List<CashFlow>, guess: Double = 0.1): Double? =
        (calculate(flows, guess) as? XirrResult.Success)?.rate
}

/** Why an instrument is left out of a return (Chavanni `returns_left_out` codes, core subset). */
enum class ReturnLeftOutReason {
    UNKNOWN_COST_OR_DATE,
    UNVALUED_TRANSFER_OUT,
    GIFT_MATCH_AMBIGUOUS,
    NON_INR_CURRENCY,
}

data class CashFlowExtraction(
    val flows: List<CashFlow>,
    /** Events skipped because amount or date was unknown (never zero-filled). */
    val skippedUnknownCount: Int,
    /**
     * Instruments with at least one skipped flow. Their terminal value
     * must be excluded alongside their flows (Chavanni left-out rule),
     * or the return is inflated by value whose cost never entered.
     */
    val skippedInstrumentIds: Set<UUID> = emptySet(),
    /** Per-instrument left-out reasons, for plain-words disclosure. */
    val leftOutReasons: Map<UUID, Set<ReturnLeftOutReason>> = emptyMap(),
)

/** INR amount, or null when the money is in another currency (never read as rupees). */
internal fun Money?.inrAmountOrNull(): BigDecimal? =
    this?.takeIf { it.currency == Money.INR }?.amount

internal fun Money?.isNonInr(): Boolean = this != null && currency != Money.INR

object Returns {
    /**
     * Investor cash flows from effective events: buys out, sells /
     * dividends / interest in, standalone fees out.
     *
     * Opening lots and transfers-in count as money put in only when the
     * original acquisition date and cost are both known — a statement
     * snapshot date or a transfer credit's amount is not a purchase
     * (Chavanni `acquisition_facts`). Transfer legs matched inside the
     * family or between the owner's own accounts ([FamilyGifts]) are
     * internal and add no flow; a partly-inside gift counts only its
     * outside part. A transfer-out with units leaving the family has
     * no recorded amount in this model, so its instrument is left out
     * (Chavanni unvalued-disposal rule) instead of silently vanishing
     * from the return. Money in a non-INR currency is likewise left
     * out, never read as rupees; there is no FX model yet.
     *
     * Pass [terminalValue]/[terminalDate] (current market value) to
     * close the series for XIRR; events after [terminalDate]
     * (including a later reversal) do not leak into the series. The
     * caller excludes [CashFlowExtraction.skippedInstrumentIds] from
     * that terminal value.
     */
    fun cashFlows(
        events: Collection<LedgerEvent>,
        terminalValue: BigDecimal? = null,
        terminalDate: LocalDate? = null,
        personByAccount: Map<UUID, UUID> = emptyMap(),
    ): CashFlowExtraction {
        val flows = mutableListOf<CashFlow>()
        var skipped = 0
        val reasons = mutableMapOf<UUID, MutableSet<ReturnLeftOutReason>>()

        fun skip(event: LedgerEvent, reason: ReturnLeftOutReason) {
            skipped++
            reasons.getOrPut(event.meta.instrumentId) { mutableSetOf() } += reason
        }

        val giftMatch = FamilyGifts.match(events, cutoff = terminalDate, personByAccount)
        for (event in effectiveEventsOf(events, asOf = terminalDate)) {
            val date: LocalDate?
            val signed: BigDecimal?
            var skipReason = ReturnLeftOutReason.UNKNOWN_COST_OR_DATE
            when (event) {
                is Buy -> {
                    date = event.meta.businessDate
                    if (event.totalCost.isNonInr() || event.fees.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.resolvedTotalCost.inrAmountOrNull()?.negate()
                    }
                }
                is OpeningLot -> {
                    // Snapshot/business date is not the purchase date.
                    date = event.acquiredDate
                    if (event.totalCost.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.resolvedTotalCost.inrAmountOrNull()?.negate()
                    }
                }
                is TransferIn -> {
                    if (giftMatch.isFullyInside(event)) continue
                    date = event.acquiredDate
                    if (event.totalCost.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.resolvedTotalCost.inrAmountOrNull()?.let { cost ->
                            -FamilyGifts.outsideAmount(
                                cost, giftMatch.insideUnitsOf(event.id), event.quantity,
                            )
                        }
                    }
                    if (event.id in giftMatch.unclearEventIds) {
                        skipReason = ReturnLeftOutReason.GIFT_MATCH_AMBIGUOUS
                        // An unclear leg's outside part is not known either.
                        skip(event, skipReason)
                        continue
                    }
                }
                is TransferOut -> {
                    if (giftMatch.isFullyInside(event)) continue
                    skip(
                        event,
                        if (event.id in giftMatch.unclearEventIds) {
                            ReturnLeftOutReason.GIFT_MATCH_AMBIGUOUS
                        } else {
                            ReturnLeftOutReason.UNVALUED_TRANSFER_OUT
                        },
                    )
                    continue
                }
                is Sell -> {
                    date = event.meta.businessDate
                    if (event.totalProceeds.isNonInr() || event.fees.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.resolvedProceeds.inrAmountOrNull()
                    }
                }
                is Dividend -> {
                    date = event.meta.businessDate
                    if (event.amount.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.amount.amount
                    }
                }
                is Interest -> {
                    date = event.meta.businessDate
                    if (event.amount.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.amount.amount
                    }
                }
                is Fee -> {
                    date = event.meta.businessDate
                    if (event.amount.isNonInr()) {
                        skipReason = ReturnLeftOutReason.NON_INR_CURRENCY
                        signed = null
                    } else {
                        signed = event.amount.amount.negate()
                    }
                }
                else -> continue
            }
            if (date == null || signed == null ||
                (terminalDate != null && date.isAfter(terminalDate))
            ) {
                // Effective events are already bounded by the terminal
                // date, so a flow date after it is an acquisition date
                // in the future for a holding already counted in the
                // terminal value: leaving the instrument out is the
                // honest reading, not silently dropping the flow.
                skip(event, skipReason)
            } else if (signed.signum() != 0) {
                flows += CashFlow(date, signed)
            }
        }
        if (terminalValue != null && terminalDate != null) {
            flows += CashFlow(terminalDate, terminalValue)
        }
        return CashFlowExtraction(
            flows = flows.sortedBy { it.date },
            skippedUnknownCount = skipped,
            skippedInstrumentIds = reasons.keys.toSet(),
            leftOutReasons = reasons.mapValues { it.value.toSet() },
        )
    }
}

/**
 * Time-weighted return. Convention: [externalFlowAtEnd] is money added during
 * the period, treated as arriving at period end, so the period return is
 * `(endValue - externalFlowAtEnd) / startValue - 1`. Callers should split
 * periods at each external flow for accuracy. Result is a fraction
 * (0.21 = 21%), or null when a period starts at zero (undefined, not 0%).
 */
data class TwrPeriod(
    val startValue: BigDecimal,
    val endValue: BigDecimal,
    val externalFlowAtEnd: BigDecimal = BigDecimal.ZERO,
)

object Twr {
    fun periodReturn(period: TwrPeriod): BigDecimal? {
        // A zero or negative base has no meaningful return (undefined,
        // not 0% and not a sign-flipped figure).
        if (period.startValue.signum() <= 0) return null
        return (period.endValue - period.externalFlowAtEnd)
            .divide(period.startValue, 10, RoundingMode.HALF_UP) - BigDecimal.ONE
    }

    fun calculate(periods: List<TwrPeriod>): BigDecimal? {
        if (periods.isEmpty()) return null
        val returns = periods.map { periodReturn(it) ?: return null }
        return linkReturns(returns)
    }

    /**
     * Chain-link period returns: Π(1 + rᵢ) − 1. A period return below
     * −100% is impossible for a long-only portfolio value and means
     * the inputs are inconsistent, so the link is null, not a
     * sign-flipped factor. Exactly −100% is a total loss and links.
     */
    fun linkReturns(returns: List<BigDecimal>): BigDecimal? {
        if (returns.isEmpty()) return null
        if (returns.any { it < BigDecimal.ONE.negate() }) return null
        var factor = BigDecimal.ONE
        for (r in returns) factor *= (BigDecimal.ONE + r)
        return factor - BigDecimal.ONE
    }
}
