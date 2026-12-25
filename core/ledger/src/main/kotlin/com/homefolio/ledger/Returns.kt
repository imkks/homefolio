package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Sell
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
    /** Annualised rate as a fraction, e.g. 0.12 = 12% p.a. */
    data class Success(val rate: Double) : XirrResult
    data class NoSolution(val reason: String) : XirrResult
}

object Xirr {
    /**
     * XIRR with ACT/365 day count from the earliest flow. Newton–Raphson from
     * [guess], with a bracket-scan + bisection fallback. Returns
     * [XirrResult.NoSolution] when flows lack both signs or no root is bracketed
     * — never a fabricated 0.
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
        val start = combined.first().date
        val years = combined.map { ChronoUnit.DAYS.between(start, it.date).toDouble() / 365.0 }
        val amounts = combined.map { it.amount.toDouble() }

        fun npv(rate: Double): Double =
            amounts.indices.sumOf { amounts[it] / (1.0 + rate).pow(years[it]) }

        fun dNpv(rate: Double): Double =
            amounts.indices.sumOf { -years[it] * amounts[it] / (1.0 + rate).pow(years[it] + 1.0) }

        // Newton–Raphson.
        var rate = guess.coerceIn(-0.99, 10.0)
        repeat(100) {
            val value = npv(rate)
            if (abs(value) < 1e-7) return XirrResult.Success(rate)
            val derivative = dNpv(rate)
            if (derivative == 0.0 || !derivative.isFinite()) return@repeat
            val next = rate - value / derivative
            if (!next.isFinite() || next <= -1.0) return@repeat
            if (abs(next - rate) < 1e-10) return XirrResult.Success(next)
            rate = next
        }
        if (abs(npv(rate)) < 1e-6) return XirrResult.Success(rate)

        // Bisection fallback: scan for a sign-changing bracket.
        val grid = listOf(-0.9999, -0.99, -0.9, -0.75, -0.5, -0.25, 0.0, 0.1, 0.25, 0.5, 1.0, 2.0, 5.0, 10.0, 100.0, 1000.0)
        var lo: Double? = null
        var loValue = 0.0
        for (candidate in grid) {
            val value = npv(candidate)
            if (value == 0.0) return XirrResult.Success(candidate)
            if (lo != null && (value < 0) != (loValue < 0)) {
                var a: Double = lo
                var b: Double = candidate
                var fa = loValue
                repeat(200) {
                    val mid = (a + b) / 2.0
                    val fm = npv(mid)
                    if (abs(fm) < 1e-9 || (b - a) < 1e-12) return XirrResult.Success(mid)
                    if ((fm < 0) == (fa < 0)) {
                        a = mid; fa = fm
                    } else {
                        b = mid
                    }
                }
                return XirrResult.Success((a + b) / 2.0)
            }
            lo = candidate
            loValue = value
        }
        return XirrResult.NoSolution("no sign-changing bracket found")
    }

    /** Convenience: rate or null when unsolvable. */
    fun rateOrNull(flows: List<CashFlow>, guess: Double = 0.1): Double? =
        (calculate(flows, guess) as? XirrResult.Success)?.rate
}

data class CashFlowExtraction(
    val flows: List<CashFlow>,
    /** Events skipped because amount or date was unknown (never zero-filled). */
    val skippedUnknownCount: Int,
)

object Returns {
    /**
     * Investor cash flows from effective events: buys out, sells/dividends/
     * interest in, standalone fees out. Opening lots and transfers are not
     * external flows. Pass [terminalValue]/[terminalDate] (current market value)
     * to close the series for XIRR. Reversed events are excluded.
     */
    fun cashFlows(
        events: Collection<LedgerEvent>,
        terminalValue: BigDecimal? = null,
        terminalDate: LocalDate? = null,
    ): CashFlowExtraction {
        val flows = mutableListOf<CashFlow>()
        var skipped = 0
        for (event in effectiveEventsOf(events, asOf = null)) {
            val date = event.meta.businessDate
            val signed: BigDecimal? = when (event) {
                is Buy -> event.resolvedTotalCost?.amount?.negate()
                is Sell -> event.resolvedProceeds?.amount
                is Dividend -> event.amount.amount
                is Interest -> event.amount.amount
                is Fee -> event.amount.amount.negate()
                else -> continue
            }
            if (date == null || signed == null) skipped++ else flows += CashFlow(date, signed)
        }
        if (terminalValue != null && terminalDate != null) {
            flows += CashFlow(terminalDate, terminalValue)
        }
        return CashFlowExtraction(flows.sortedBy { it.date }, skipped)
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
        if (period.startValue.signum() == 0) return null
        return (period.endValue - period.externalFlowAtEnd)
            .divide(period.startValue, 10, RoundingMode.HALF_UP) - BigDecimal.ONE
    }

    fun calculate(periods: List<TwrPeriod>): BigDecimal? {
        if (periods.isEmpty()) return null
        val returns = periods.map { periodReturn(it) ?: return null }
        return linkReturns(returns)
    }

    /** Chain-link period returns: Π(1 + rᵢ) − 1. */
    fun linkReturns(returns: List<BigDecimal>): BigDecimal? {
        if (returns.isEmpty()) return null
        var factor = BigDecimal.ONE
        for (r in returns) factor *= (BigDecimal.ONE + r)
        return factor - BigDecimal.ONE
    }
}
