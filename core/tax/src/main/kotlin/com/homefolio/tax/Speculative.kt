package com.homefolio.tax

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class TradeSide { BUY, SELL }

/**
 * One exchange fill. [amountTotal] is quantity x price before charges;
 * [charges] excludes STT, which is split and shown but never deducted
 * (Chavanni's convention, same as its capital-gains rows).
 * [isShareOrEtf] false for mutual-fund units/SGBs: those same-day
 * trades stay on plain FIFO, never speculative.
 */
data class IntradayTrade(
    val id: String,
    val accountId: String,
    val instrumentId: String,
    val date: LocalDate,
    val side: TradeSide,
    val quantity: BigDecimal,
    val amountTotal: BigDecimal,
    val charges: BigDecimal = BigDecimal.ZERO,
    val stt: BigDecimal = BigDecimal.ZERO,
    val isShareOrEtf: Boolean = true,
)

data class SpeculativeMatch(
    val buyTradeId: String,
    val sellTradeId: String,
    val accountId: String,
    val instrumentId: String,
    val date: LocalDate,
    val quantity: BigDecimal,
    val buyAmount: BigDecimal,
    val buyCharges: BigDecimal,
    val buyStt: BigDecimal,
    val saleAmount: BigDecimal,
    val saleCharges: BigDecimal,
    val saleStt: BigDecimal,
    /** sale - sale charges - buy - buy charges; STT not deducted. */
    val gain: BigDecimal,
)

data class SpeculativeResult(
    val matches: List<SpeculativeMatch>,
    /** Net delivered quantity per trade id left for FIFO (unmatched remainder). */
    val unmatchedQuantityByTradeId: Map<String, BigDecimal>,
    val netGain: BigDecimal,
    val warnings: List<String>,
)

/**
 * Intraday/speculative matching (old s.43(5), s.73; 2025 Act
 * s.66(31), s.113), ported from Chavanni: a same-day buy and sell of
 * the same share/ETF in the same account is matched first and treated
 * as speculation business income at slab, kept out of every
 * capital-gains total; only the net delivered remainder goes through
 * FIFO. Never netted across accounts. Matching order is input order
 * (caller sorts by execution time). Amounts/charges/STT are allocated
 * by quantity, paise-conserving: the unmatched remainder keeps the
 * residual. Same-day matching before FIFO is not verified in
 * Chavanni (no Act/Rule/circular prescribes it).
 */
object Speculative {

    fun match(trades: List<IntradayTrade>): SpeculativeResult {
        require(trades.map { it.id }.distinct().size == trades.size) {
            "intraday trade ids must be unique"
        }
        val matches = mutableListOf<SpeculativeMatch>()
        val remaining = trades.associate { it.id to it.quantity }.toMutableMap()
        val allocated = mutableMapOf<String, BigDecimal>() // amount allocated so far
        fun alloc(trade: IntradayTrade, qty: BigDecimal, total: BigDecimal, field: String): BigDecimal {
            // Cumulative rounding: share = rounded entitlement for the
            // quantity matched so far minus already allocated. Per-fill
            // rounding can overshoot the total (many small fills) and
            // leave a negative residual for the FIFO remainder.
            val alreadyQty = trade.quantity - remaining.getValue(trade.id)
            val key = trade.id + ":" + field
            val already = allocated[key] ?: BigDecimal.ZERO
            val entitlement = if (alreadyQty + qty >= trade.quantity) {
                total
            } else {
                (total * (alreadyQty + qty))
                    .divide(trade.quantity, 2, RoundingMode.HALF_UP)
            }
            val share = entitlement - already
            allocated[key] = entitlement
            return share
        }

        val groups = trades.filter { it.isShareOrEtf }
            .groupBy { Triple(it.accountId, it.instrumentId, it.date) }
        for ((_, group) in groups) {
            val buys = group.filter { it.side == TradeSide.BUY }
            val sells = group.filter { it.side == TradeSide.SELL }
            for (sell in sells) {
                for (buy in buys) {
                    val qty = minOf(
                        remaining.getValue(buy.id), remaining.getValue(sell.id),
                    )
                    if (qty.signum() <= 0) continue
                    val buyAmount = alloc(buy, qty, buy.amountTotal, "buyAmount")
                    val buyCharges = alloc(buy, qty, buy.charges, "buyCharges")
                    val buyStt = alloc(buy, qty, buy.stt, "buyStt")
                    val saleAmount = alloc(sell, qty, sell.amountTotal, "saleAmount")
                    val saleCharges = alloc(sell, qty, sell.charges, "saleCharges")
                    val saleStt = alloc(sell, qty, sell.stt, "saleStt")
                    remaining[buy.id] = remaining.getValue(buy.id) - qty
                    remaining[sell.id] = remaining.getValue(sell.id) - qty
                    matches += SpeculativeMatch(
                        buyTradeId = buy.id, sellTradeId = sell.id,
                        accountId = buy.accountId, instrumentId = buy.instrumentId,
                        date = buy.date, quantity = qty,
                        buyAmount = buyAmount, buyCharges = buyCharges, buyStt = buyStt,
                        saleAmount = saleAmount, saleCharges = saleCharges,
                        saleStt = saleStt,
                        gain = saleAmount - saleCharges - buyAmount - buyCharges,
                    )
                }
            }
        }
        return SpeculativeResult(
            matches = matches,
            unmatchedQuantityByTradeId = remaining.filterValues { it.signum() > 0 },
            netGain = matches.fold(BigDecimal.ZERO) { a, m -> a + m.gain },
            warnings = if (matches.isEmpty()) emptyList() else listOf(
                "Same-day trades matched as speculative (slab, not capital " +
                    "gains); matching before FIFO is not verified. A speculation " +
                    "loss sets off only against speculation profit and carries " +
                    "forward 4 years.",
            ),
        )
    }

    /**
     * Speculation loss set-off for one FY: current profit first absorbs
     * brought-forward losses oldest first; unused losses older than
     * 4 assessment years expire. Returns taxable profit and the
     * carry-forward vintages (loss FY -> amount) including this year.
     */
    fun setOff(
        financialYear: FiscalYear,
        netSpeculativeGain: BigDecimal,
        broughtForward: Map<FiscalYear, BigDecimal> = emptyMap(),
    ): Pair<BigDecimal, Map<FiscalYear, BigDecimal>> {
        val live = broughtForward.filter { (fy, amount) ->
            amount.signum() > 0 && financialYear.startYear - fy.startYear in 1..4
        }.toSortedMap(compareBy { it.startYear }).toMutableMap()
        if (netSpeculativeGain.signum() <= 0) {
            if (netSpeculativeGain.signum() < 0) {
                live[financialYear] = (live[financialYear] ?: BigDecimal.ZERO) -
                    netSpeculativeGain
            }
            return BigDecimal.ZERO to live
        }
        var profit = netSpeculativeGain
        for ((fy, amount) in live.toMap()) {
            val used = minOf(profit, amount)
            profit -= used
            if (used >= amount) live.remove(fy) else live[fy] = amount - used
            if (profit.signum() == 0) break
        }
        return profit to live
    }
}
