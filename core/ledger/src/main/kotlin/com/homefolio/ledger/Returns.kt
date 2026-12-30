package com.homefolio.ledger

import com.homefolio.model.Buy
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.expm1
import kotlin.math.ln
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
     * XIRR with ACT/365 day count from the earliest flow, ported
     * from Chavanni `returns.py:xirr`. Spans under 365 days return
     * the simple return with `annualised = false`. Longer spans
     * search r in [-99.9999%, +10000%] in log-factor u = ln(1 + r):
     * one sign change (or running totals proving at most one root)
     * bisects the whole range; otherwise a u-grid plus recursive
     * derivative-zero isolation finds every root, including close
     * pairs inside one grid cell and tangent (even-multiplicity)
     * roots, with 60-digit Decimal confirmation of exact/tangent
     * zeros and of the range endpoints. The root closest to 12%
     * wins; more than one distinct root sets [Success.multiRootWarning].
     * Amounts are normalised in Decimal first, so extreme scales
     * (1e400 / 1e-400) stay finite. [guess] is kept for API
     * compatibility; the oracle search does not use a guess.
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
            // Oracle: the simple-return branch never warns multi-root.
            return XirrResult.Success(
                rate = simple,
                annualised = false,
                multiRootWarning = false,
            )
        }

        val start = combined.first().date
        val maxAbs = combined.maxOf { it.amount.abs() }
        // (days, amount / maxAbs) in Decimal, as the oracle's norm_dec.
        val normDec: List<Pair<Long, BigDecimal>> = combined.map {
            ChronoUnit.DAYS.between(start, it.date) to
                it.amount.divide(maxAbs, MC60)
        }
        val pts: List<Pair<Double, Double>> = normDec.mapNotNull { (days, amount) ->
            val c = amount.toDouble()
            if (c == 0.0) null else (days / 365.0) to c
        }
        if (pts.size < 2 || pts.none { it.second > 0.0 } || pts.none { it.second < 0.0 }) {
            return XirrResult.NoSolution("no sign-changing bracket found")
        }
        val signs = pts.map { if (it.second > 0.0) 1 else -1 }
        val signChanges = (1 until signs.size).count { signs[it] != signs[it - 1] }

        val uMin = ln(1e-6)
        val uMax = ln(101.0)
        val rawRoots = mutableListOf<Double>()

        // One sign change means at most one root; running totals
        // can prove it for more changes (unless a flow too small
        // for Double was dropped from pts).
        val provenTotal = if (signChanges > 1 && pts.size == normDec.size) {
            totalIfAtMostOneRoot(combined.map { it.amount })
        } else {
            null
        }
        if (signChanges == 1 || provenTotal != null) {
            val uMinDec = lnDecimal(BigDecimal("1e-6"))
            val uMaxDec = lnDecimal(BigDecimal("101"))
            var (fLo, sLo) = derivScaled(uMin, pts, 0)
            var (fHi, sHi) = derivScaled(uMax, pts, 0)
            if (fLo.isFinite() && sLo > 0.0 && abs(fLo) <= 1e-12 * sLo) {
                val (confirmed, decSign) = confirmZeroDecimal(uMin, normDec, uMinDec)
                if (confirmed != null) {
                    rawRoots += confirmed
                } else if (decSign != null && decSign != 0.0) {
                    fLo = decSign * 1e-15 * sLo
                }
            }
            if (rawRoots.isEmpty() && fHi.isFinite() && sHi > 0.0 && abs(fHi) <= 1e-12 * sHi) {
                val (confirmed, decSign) = confirmZeroDecimal(uMax, normDec, uMaxDec)
                if (confirmed != null) {
                    rawRoots += confirmed
                } else if (decSign != null && decSign != 0.0) {
                    fHi = decSign * 1e-15 * sHi
                }
            }
            if (rawRoots.isEmpty() && fLo.isFinite() && fHi.isFinite() && fLo * fHi < 0.0) {
                if ((sLo > 0.0 && abs(fLo) < 1e-9 * sLo) ||
                    (sHi > 0.0 && abs(fHi) < 1e-9 * sHi)
                ) {
                    bisectDecimal(uMin, uMax, normDec, uMinDec, uMaxDec)
                        ?.let { rawRoots += it }
                } else {
                    rawRoots += bisectDeriv(pts, uMin, uMax, fLo, 0)
                }
            }
        } else {
            val grid = sortedSetOf(uMin, 0.0, uMax)
            var k = 0
            while (k <= ((-2.0 - uMin) / 0.2).toInt()) {
                grid += uMin + 0.2 * k
                k++
            }
            for (i in 0 until 350) grid += -2.0 + 0.01 * i
            k = 0
            while (k <= ((uMax - 1.5) / 0.1).toInt()) {
                grid += 1.5 + 0.1 * k
                k++
            }
            val maxOrder = minOf(signChanges - 1, 4)
            rawRoots += findZeros(pts, grid.toList(), 0, maxOrder, normDec, uMin, uMax)
        }

        val roots = mutableListOf<Double>()
        for (r in rawRoots.map { expm1(it) }.sorted()) {
            if (roots.isEmpty() || abs(r - roots.last()) > 1e-10 * maxOf(1.0, abs(r))) {
                roots += r
            }
        }
        if (roots.isEmpty()) {
            return XirrResult.NoSolution("no sign-changing bracket found")
        }
        val best = roots.minByOrNull { abs(it - 0.12) }!!
        return XirrResult.Success(
            rate = best,
            annualised = true,
            multiRootWarning = roots.size > 1,
        )
    }

    /** Convenience: rate or null when unsolvable. See [Success.annualised]. */
    fun rateOrNull(flows: List<CashFlow>, guess: Double = 0.1): Double? =
        (calculate(flows, guess) as? XirrResult.Success)?.rate

    // ------------------------------------------------------------ oracle port

    private val MC60 = MathContext(60)
    private val LN2 = BigDecimal(
        "0.693147180559945309417232121458176568075500134360255254120680",
    )

    /** `(exp(-m) * g^(order)(u), scale)` for g(u) = sum(c_i * exp(-u * t_i)). */
    private fun derivScaled(
        u: Double,
        pts: List<Pair<Double, Double>>,
        order: Int,
    ): Pair<Double, Double> {
        val m = pts.maxOf { -u * it.first }
        var value = 0.0
        var scale = 0.0
        for ((t, c) in pts) {
            val e = exp(-u * t - m)
            val coeff = if (order == 0) c else c * (-t).pow(order)
            val term = coeff * e
            value += term
            scale += abs(term)
        }
        return value to scale
    }

    /** `(g, g', g'', scale)`, all scaled by exp(-m), in 60-digit Decimal. */
    private fun evalDecimal(
        u: BigDecimal,
        tDec: List<Pair<BigDecimal, BigDecimal>>,
    ): Array<BigDecimal> {
        val m = tDec.maxOf { -u * it.first }
        var g = BigDecimal.ZERO
        var gp = BigDecimal.ZERO
        var gpp = BigDecimal.ZERO
        var scale = BigDecimal.ZERO
        for ((t, c) in tDec) {
            val term = c.multiply(expDecimal(-u * t - m), MC60)
            g += term
            gp -= t.multiply(term, MC60)
            gpp += t.multiply(t, MC60).multiply(term, MC60)
            scale += term.abs()
        }
        return arrayOf(g, gp, gpp, scale)
    }

    private fun tDecOf(normDec: List<Pair<Long, BigDecimal>>) =
        normDec.map { (days, amount) ->
            BigDecimal(days).divide(BigDecimal(365), MC60) to amount
        }

    /**
     * Genuine zero check in Decimal: `(confirmed_u, decimal_sign)`.
     * A non-zero sign replaces a float cancellation zero so an
     * adjacent interval still brackets a nearby root.
     */
    private fun confirmZeroDecimal(
        u: Double,
        normDec: List<Pair<Long, BigDecimal>>,
        exactU: BigDecimal? = null,
    ): Pair<Double?, Double?> {
        val uDec = exactU ?: BigDecimal(u.toString())
        val (g, _, _, scale) = evalDecimal(uDec, tDecOf(normDec))
        if (scale.signum() > 0 && g.abs() <= BigDecimal("1e-40") * scale) {
            return uDec.toDouble() to 0.0
        }
        return null to when {
            g.signum() > 0 -> 1.0
            g.signum() < 0 -> -1.0
            else -> 0.0
        }
    }

    /** Confirm a tangent root at g'(u) = 0 in Decimal (Newton on g'). */
    private fun confirmTangentRootDecimal(
        uInit: Double,
        normDec: List<Pair<Long, BigDecimal>>,
        uMin: Double,
        uMax: Double,
    ): Double? {
        val tDec = tDecOf(normDec)
        var u = BigDecimal(uInit.toString())
        val lo = BigDecimal(maxOf(uMin, uInit - 0.1).toString())
        val hi = BigDecimal(minOf(uMax, uInit + 0.1).toString())
        repeat(40) {
            val (_, gp, gpp, _) = evalDecimal(u, tDec)
            if (gpp.signum() == 0) return@repeat
            val step = gp.divide(gpp, MC60)
            val next = u - step
            if (next < lo || next > hi) return@repeat
            u = next
            if (step.abs() < BigDecimal("1e-45")) return@repeat
        }
        val (g, _, _, scale) = evalDecimal(u, tDec)
        if (scale.signum() > 0 && g.abs() <= BigDecimal("1e-40") * scale) {
            // Tangent only if g does not change sign across u.
            val eps = BigDecimal("1e-6")
            val gLeft = evalDecimal(maxOf(BigDecimal(uMin.toString()), u - eps), tDec)[0]
            val gRight = evalDecimal(minOf(BigDecimal(uMax.toString()), u + eps), tDec)[0]
            if (gLeft * gRight >= BigDecimal.ZERO) return u.toDouble()
        }
        return null
    }

    /** Verify a sign change on [lo, hi] and bisect in Decimal. */
    private fun bisectDecimal(
        lo: Double,
        hi: Double,
        normDec: List<Pair<Long, BigDecimal>>,
        loDec: BigDecimal? = null,
        hiDec: BigDecimal? = null,
    ): Double? {
        val tDec = tDecOf(normDec)
        var loD = loDec ?: BigDecimal(lo.toString())
        var hiD = hiDec ?: BigDecimal(hi.toString())
        var (gLo, _, _, sLo) = evalDecimal(loD, tDec)
        val (gHi, _, _, sHi) = evalDecimal(hiD, tDec)
        if (sLo.signum() > 0 && gLo.abs() <= BigDecimal("1e-40") * sLo) {
            return loD.toDouble()
        }
        if (sHi.signum() > 0 && gHi.abs() <= BigDecimal("1e-40") * sHi) {
            return hiD.toDouble()
        }
        if (gLo * gHi >= BigDecimal.ZERO) return null
        repeat(90) {
            val mid = (loD + hiD).divide(BigDecimal(2), MC60)
            val gMid = evalDecimal(mid, tDec)[0]
            if (gMid.signum() == 0 || hiD - loD < BigDecimal("1e-20")) {
                return mid.toDouble()
            }
            if (gLo * gMid < BigDecimal.ZERO) {
                hiD = mid
            } else {
                loD = mid
                gLo = gMid
            }
        }
        return ((loD + hiD).divide(BigDecimal(2), MC60)).toDouble()
    }

    private fun bisectDeriv(
        pts: List<Pair<Double, Double>>,
        lo: Double,
        hi: Double,
        flo: Double,
        order: Int,
    ): Double {
        var a = lo
        var b = hi
        var fa = flo
        repeat(80) {
            val mid = 0.5 * (a + b)
            val (fMid, scale) = derivScaled(mid, pts, order)
            if (!fMid.isFinite()) return@repeat
            if ((scale > 0.0 && abs(fMid) <= 1e-14 * scale) || b - a < 1e-14) {
                return mid
            }
            if (fa * fMid < 0.0) {
                b = mid
            } else {
                a = mid
                fa = fMid
            }
        }
        return 0.5 * (a + b)
    }

    /** Recursively isolate zeros of g^(order) via higher-derivative critical points. */
    private fun findZeros(
        pts: List<Pair<Double, Double>>,
        grid: List<Double>,
        order: Int,
        maxOrder: Int,
        normDec: List<Pair<Long, BigDecimal>>,
        uMin: Double,
        uMax: Double,
    ): List<Double> {
        val crits: List<Double>
        val sampleU: List<Double>
        if (order < maxOrder) {
            crits = findZeros(pts, grid, order + 1, maxOrder, normDec, uMin, uMax)
            sampleU = (grid.toSet() + crits.toSet()).sorted()
        } else {
            crits = emptyList()
            sampleU = grid
        }
        val vals = sampleU.map { derivScaled(it, pts, order) }.toMutableList()
        val critSet = crits.toSet()
        val roots = mutableListOf<Double>()
        val confirmedZeros = mutableSetOf<Int>()
        val uMinDec = if (order == 0) lnDecimal(BigDecimal("1e-6")) else null
        val uMaxDec = if (order == 0) lnDecimal(BigDecimal("101")) else null

        for ((idx, u) in sampleU.withIndex()) {
            val (f, scale) = vals[idx]
            if (!f.isFinite() || scale <= 0.0) continue
            if (order == 0) {
                if (u in critSet && abs(f) <= 1e-8 * scale) {
                    val confirmed = confirmTangentRootDecimal(u, normDec, uMin, uMax)
                    if (confirmed != null) {
                        roots += confirmed
                        confirmedZeros += idx
                        continue
                    }
                }
                if (abs(f) <= 1e-12 * scale) {
                    val exactU = when (idx) {
                        0 -> uMinDec
                        sampleU.lastIndex -> uMaxDec
                        else -> null
                    }
                    val (confirmed, decSign) = confirmZeroDecimal(u, normDec, exactU)
                    if (confirmed != null) {
                        roots += confirmed
                        confirmedZeros += idx
                    } else if (decSign != null && decSign != 0.0) {
                        vals[idx] = decSign * 1e-15 * scale to scale
                    }
                }
            } else if (abs(f) <= 1e-13 * scale) {
                roots += u
            }
        }

        for (i in 0 until sampleU.size - 1) {
            if (i in confirmedZeros || i + 1 in confirmedZeros) continue
            val (f0, s0) = vals[i]
            val (f1, s1) = vals[i + 1]
            if (!f0.isFinite() || !f1.isFinite()) continue
            if (f0 * f1 < 0.0) {
                if (order == 0 &&
                    ((s0 > 0.0 && abs(f0) < 1e-9 * s0) ||
                        (s1 > 0.0 && abs(f1) < 1e-9 * s1))
                ) {
                    bisectDecimal(
                        sampleU[i], sampleU[i + 1], normDec,
                        loDec = if (i == 0) uMinDec else null,
                        hiDec = if (i + 1 == sampleU.lastIndex) uMaxDec else null,
                    )?.let { roots += it }
                } else {
                    roots += bisectDeriv(pts, sampleU[i], sampleU[i + 1], f0, order)
                }
            }
        }
        return roots.sorted()
    }

    /**
     * Exact total of flows whose running totals allow only one
     * root, or null when unproven (oracle
     * `_total_if_at_most_one_root`; Decimal sums are exact here).
     */
    private fun totalIfAtMostOneRoot(amounts: List<BigDecimal>): BigDecimal? {
        val totals = mutableListOf<BigDecimal>()
        var running = BigDecimal.ZERO
        for (amount in amounts) {
            running += amount
            totals += running
        }
        if (amounts.first().signum() > 0 || amounts.last().signum() < 0 ||
            totals.dropLast(1).any { it.signum() > 0 }
        ) {
            return null
        }
        val firstIn = amounts.indexOfFirst { it.signum() > 0 }
        if (totals.last().signum() >= 0 ||
            totals.subList(firstIn, totals.size - 1).all { it <= totals.last() }
        ) {
            return totals.last()
        }
        return null
    }

    /** exp(x) at 60 digits: range-reduce by ln2, then Taylor. */
    private fun expDecimal(x: BigDecimal): BigDecimal {
        if (x < BigDecimal("-200")) return BigDecimal.ZERO
        val k = x.divide(LN2, MC60).setScale(0, RoundingMode.HALF_UP).toInt()
        val r = x - LN2 * BigDecimal(k)
        var sum = BigDecimal.ONE
        var term = BigDecimal.ONE
        for (n in 1..80) {
            term = term.multiply(r, MC60).divide(BigDecimal(n), MC60)
            sum += term
            if (term.abs() < BigDecimal("1e-65")) break
        }
        return if (k >= 0) {
            sum.multiply(BigDecimal(2).pow(k), MC60)
        } else {
            sum.divide(BigDecimal(2).pow(-k), MC60)
        }
    }

    /** ln(x) at 60 digits for x > 0: reduce by powers of two, atanh series. */
    private fun lnDecimal(x: BigDecimal): BigDecimal {
        var m = x
        var k = 0
        val sqrt2 = BigDecimal("1.41421356237309504880168872420969807856967187537695")
        while (m > sqrt2) {
            m = m.divide(BigDecimal(2), MC60)
            k++
        }
        while (m < BigDecimal.ONE.divide(sqrt2, MC60)) {
            m *= BigDecimal(2)
            k--
        }
        val z = (m - BigDecimal.ONE).divide(m + BigDecimal.ONE, MC60)
        val z2 = z.multiply(z, MC60)
        var sum = BigDecimal.ZERO
        var term = z
        var n = 1
        while (n <= 200) {
            sum += term.divide(BigDecimal(n), MC60)
            term = term.multiply(z2, MC60)
            if (term.abs() < BigDecimal("1e-65")) break
            n += 2
        }
        return LN2 * BigDecimal(k) + BigDecimal(2).multiply(sum, MC60)
    }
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
     * dividends / interest in, standalone fees out. A dividend
     * reinvestment is internal (Chavanni `DIVIDEND_REINVEST` is in
     * neither INFLOW_TYPES nor OUTFLOW_TYPES, returns.py:78-104):
     * no flow, and never a left-out reason — even when its cost or
     * date is unknown, because no external money moved either way.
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
                // Internal: units arrived, no external money moved.
                is DividendReinvest -> continue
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
