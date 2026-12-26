package com.homefolio.ledger

import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.PanScope
import com.homefolio.model.QualityReason
import com.homefolio.model.QualityState
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import com.homefolio.model.roundToPaisa
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class HoldingKey(val accountId: UUID, val instrumentId: UUID, val personId: UUID?)

/**
 * An open FIFO lot. [totalCostRemaining] is null when cost is unknown — unknown
 * is never represented as zero. Total cost (not unit cost) is the stored truth,
 * so splits/bonus/partial sells preserve it exactly; [unitCost] is derived.
 */
data class Lot(
    val sourceEventId: UUID,
    val key: HoldingKey,
    val acquiredDate: LocalDate?,
    val quantityRemaining: BigDecimal,
    val originalQuantity: BigDecimal,
    val totalCostRemaining: BigDecimal?,
    val quality: DataQuality,
) {
    val unitCost: BigDecimal?
        get() = totalCostRemaining?.let {
            if (quantityRemaining.signum() == 0) null
            else it.divide(quantityRemaining, 8, RoundingMode.HALF_UP)
        }
}

/** One lot's contribution to a sell/transfer-out. Null money = unknown, not zero. */
data class LotConsumption(
    val lotSourceEventId: UUID?,
    val quantity: BigDecimal,
    val acquiredDate: LocalDate?,
    val unitCost: BigDecimal?,
    val costBasis: BigDecimal?,
    val proceedsAllocated: BigDecimal?,
    val gain: BigDecimal?,
    val holdingDays: Long?,
)

data class RealizedGain(
    val sellEventId: UUID,
    val key: HoldingKey,
    val businessDate: LocalDate?,
    val quantity: BigDecimal,
    /** Null when proceeds unknown. */
    val proceeds: BigDecimal?,
    /** Sum over known-cost lots only. See [unknownCostQuantity]. */
    val costBasisKnown: BigDecimal,
    /** Quantity whose cost is unknown (incl. oversold excess). Excluded, not zero-costed. */
    val unknownCostQuantity: BigDecimal,
    /** Null unless proceeds and full cost basis are known. */
    val gain: BigDecimal?,
    val consumptions: List<LotConsumption>,
    val quality: DataQuality,
)

data class TransferOutRecord(
    val eventId: UUID,
    val key: HoldingKey,
    val businessDate: LocalDate?,
    val quantity: BigDecimal,
    /** FIFO lots removed, with cost/date — for pairing with a TransferIn elsewhere. */
    val consumptions: List<LotConsumption>,
)

data class Holding(
    val key: HoldingKey,
    val quantity: BigDecimal,
    /** Invested amount over known-cost quantity only (paisa-rounded). */
    val investedKnown: BigDecimal,
    val knownCostQuantity: BigDecimal,
    val unknownCostQuantity: BigDecimal,
    /** Null when any quantity has unknown cost — never understated as known-only. */
    val totalInvested: BigDecimal?,
    /** Null when any quantity has unknown cost, or quantity is zero. */
    val avgCost: BigDecimal?,
    /** Average over the known-cost portion only; null when none is known. */
    val avgCostKnownPortion: BigDecimal?,
    val lots: List<Lot>,
    val quality: DataQuality,
)

/**
 * A position that was sold down to quantity zero (no open lots) and has at
 * least one realised disposal. A position closed only by transfer-out is
 * not here: that is not a realised gain. A position bought back after
 * closing is open again and also not here.
 *
 * Unknown stays unknown: [proceeds] / [realisedGain] are null when any
 * contributing sell had unknown proceeds or unknown-cost quantity; they
 * are never understated as the known-only sum. [costBasisKnown] is the
 * known-cost portion only, with [unknownCostQuantity] saying what it omits.
 */
data class ClosedPosition(
    val key: HoldingKey,
    /** Total quantity sold across all sells for this key. */
    val quantitySold: BigDecimal,
    /** Null when any sell's proceeds are unknown. */
    val proceeds: BigDecimal?,
    /** Cost basis over known-cost quantity only (paisa-rounded). */
    val costBasisKnown: BigDecimal,
    /** Sold quantity whose cost is unknown (incl. oversold excess). */
    val unknownCostQuantity: BigDecimal,
    /** Null unless every sell's gain is fully known. */
    val realisedGain: BigDecimal?,
    val sellCount: Int,
    val firstSellDate: LocalDate?,
    val lastSellDate: LocalDate?,
    val quality: DataQuality,
)

data class IncomeSummary(
    val dividends: BigDecimal = BigDecimal.ZERO,
    val interest: BigDecimal = BigDecimal.ZERO,
    val fees: BigDecimal = BigDecimal.ZERO,
)

data class ProjectionIssue(
    val eventId: UUID?,
    val reason: QualityReason,
    val message: String,
)

data class ProjectionResult(
    /** Open holdings (quantity > 0), sorted by account/instrument for determinism. */
    val holdings: List<Holding>,
    /** Sold-to-zero positions with realised gain, latest sale first. */
    val closedPositions: List<ClosedPosition> = emptyList(),
    val realizedGains: List<RealizedGain>,
    val transfersOut: List<TransferOutRecord>,
    val income: IncomeSummary,
    val incomeByKey: Map<HoldingKey, IncomeSummary>,
    val issues: List<ProjectionIssue>,
    /** Events actually applied, in projection order. */
    val appliedEvents: List<LedgerEvent>,
) {
    fun holding(key: HoldingKey): Holding? = holdings.firstOrNull { it.key == key }

    /** Total realised gain over sells whose gain is fully known; see [unknownGainSellCount]. */
    val totalRealizedGainKnown: BigDecimal
        get() = realizedGains.mapNotNull { it.gain }.fold(BigDecimal.ZERO, BigDecimal::add)

    val unknownGainSellCount: Int get() = realizedGains.count { it.gain == null }
}

private class MutableLot(
    val sourceEventId: UUID,
    val key: HoldingKey,
    val acquiredDate: LocalDate?,
    var quantity: BigDecimal,
    val originalQuantity: BigDecimal,
    var totalCost: BigDecimal?,
    val quality: DataQuality,
) {
    fun snapshot(): Lot = Lot(
        sourceEventId, key, acquiredDate, quantity.norm(), originalQuantity,
        totalCost?.roundToPaisa(), quality,
    )
}

private fun BigDecimal.norm(): BigDecimal =
    if (signum() == 0) BigDecimal.ZERO else stripTrailingZeros()

private fun BigDecimal.qtyScale(): BigDecimal = setScale(8, RoundingMode.HALF_UP).norm()

/**
 * FIFO projection: events → holdings + realised gains. Pure and deterministic;
 * the same effective event set always yields the same result. Reversals are
 * applied by exclusion, so reversing an event restores the prior state exactly.
 */
object HoldingsProjector {

    fun project(
        events: Collection<LedgerEvent>,
        asOf: LocalDate? = null,
        scope: PanScope = PanScope.Family,
    ): ProjectionResult {
        // Person scope excludes unattributed (personId == null) events: tax must
        // never guess which PAN an event belongs to.
        val scoped = events.filter { scope.includes(it.meta.personId) }
        val effective = effectiveEventsOf(scoped, asOf)

        val lotsByKey = linkedMapOf<HoldingKey, ArrayDeque<MutableLot>>()
        val realized = mutableListOf<RealizedGain>()
        val transfersOut = mutableListOf<TransferOutRecord>()
        val issues = mutableListOf<ProjectionIssue>()
        var income = IncomeSummary()
        val incomeByKey = mutableMapOf<HoldingKey, IncomeSummary>()

        fun keyOf(e: LedgerEvent) = HoldingKey(e.meta.accountId, e.meta.instrumentId, e.meta.personId)

        fun addLot(e: LedgerEvent, qty: BigDecimal, totalCost: BigDecimal?, acquired: LocalDate?) {
            val key = keyOf(e)
            val quality = e.meta.quality.merge(DataQuality.of(totalCost, acquired))
            if (totalCost == null) {
                issues += ProjectionIssue(e.id, QualityReason.UNKNOWN_COST,
                    "lot from ${e::class.simpleName} has unknown cost; excluded from invested totals")
            }
            if (acquired == null) {
                issues += ProjectionIssue(e.id, QualityReason.UNKNOWN_DATE,
                    "lot from ${e::class.simpleName} has unknown acquisition date")
            }
            lotsByKey.getOrPut(key) { ArrayDeque() }.addLast(
                MutableLot(e.id, key, acquired, qty, qty, totalCost, quality),
            )
        }

        /**
         * Consume [quantity] FIFO from [key]. Returns consumptions; any excess
         * beyond open lots becomes a final unknown-cost consumption (oversell).
         * [proceeds] is allocated pro-rata with paisa residual on the last slice.
         */
        fun consume(
            e: LedgerEvent,
            key: HoldingKey,
            quantity: BigDecimal,
            proceeds: BigDecimal?,
        ): List<LotConsumption> {
            val queue = lotsByKey[key] ?: ArrayDeque()
            val slices = mutableListOf<Triple<MutableLot?, BigDecimal, BigDecimal?>>() // lot, qty, cost
            var remaining = quantity
            while (remaining.signum() > 0 && queue.isNotEmpty()) {
                val lot = queue.first()
                val take = minOf(lot.quantity, remaining)
                val cost = lot.totalCost?.let { total ->
                    if (take.compareTo(lot.quantity) == 0) total
                    else total.multiply(take).divide(lot.quantity, 8, RoundingMode.HALF_UP)
                }
                if (lot.totalCost != null && cost != null) lot.totalCost = lot.totalCost!! - cost
                lot.quantity -= take
                if (lot.quantity.signum() == 0) queue.removeFirst()
                slices += Triple(lot, take, cost)
                remaining -= take
            }
            if (remaining.signum() > 0) {
                issues += ProjectionIssue(e.id, QualityReason.OVERSOLD,
                    "disposal of $quantity exceeds open lots by $remaining; excess treated as unknown cost")
                slices += Triple(null, remaining, null)
            }
            var allocated = BigDecimal.ZERO
            return slices.mapIndexed { index, (lot, qty, cost) ->
                val proceedsSlice = proceeds?.let { total ->
                    if (index == slices.lastIndex) (total - allocated).roundToPaisa()
                    else total.multiply(qty).divide(quantity, 2, RoundingMode.HALF_UP)
                        .also { allocated += it }
                }
                val costBasis = cost?.roundToPaisa()
                LotConsumption(
                    lotSourceEventId = lot?.sourceEventId,
                    quantity = qty.norm(),
                    acquiredDate = lot?.acquiredDate,
                    unitCost = if (lot != null && cost != null && qty.signum() > 0)
                        cost.divide(qty, 8, RoundingMode.HALF_UP) else null,
                    costBasis = costBasis,
                    proceedsAllocated = proceedsSlice,
                    gain = if (costBasis != null && proceedsSlice != null)
                        proceedsSlice - costBasis else null,
                    holdingDays = if (lot?.acquiredDate != null && e.meta.businessDate != null)
                        ChronoUnit.DAYS.between(lot.acquiredDate, e.meta.businessDate) else null,
                )
            }
        }

        fun applyCorporateAction(e: LedgerEvent, factor: BigDecimal) {
            val matched = lotsByKey.entries.filter { (key, queue) ->
                key.accountId == e.meta.accountId && key.instrumentId == e.meta.instrumentId &&
                    (e.meta.personId == null || key.personId == e.meta.personId) && queue.isNotEmpty()
            }
            if (matched.isEmpty()) {
                issues += ProjectionIssue(e.id, QualityReason.CORPORATE_ACTION_UNAPPLIED,
                    "${e::class.simpleName} matched no open lots")
                return
            }
            // Total cost is unchanged; only quantity (hence derived unit cost) moves.
            matched.forEach { (_, queue) -> queue.forEach { it.quantity = (it.quantity * factor).qtyScale() } }
        }

        for (event in effective) {
            val key = keyOf(event)
            when (event) {
                is Buy -> addLot(event, event.quantity, event.resolvedTotalCost?.amount,
                    event.meta.businessDate)
                is OpeningLot -> addLot(event, event.quantity, event.resolvedTotalCost?.amount,
                    event.acquiredDate ?: event.meta.businessDate)
                is TransferIn -> addLot(event, event.quantity, event.resolvedTotalCost?.amount,
                    event.acquiredDate ?: event.meta.businessDate)
                is Sell -> {
                    val proceeds = event.resolvedProceeds?.amount?.roundToPaisa()
                    val consumptions = consume(event, key, event.quantity, proceeds)
                    val unknownQty = consumptions.filter { it.costBasis == null }
                        .fold(BigDecimal.ZERO) { acc, c -> acc + c.quantity }
                    val costKnown = consumptions.mapNotNull { it.costBasis }
                        .fold(BigDecimal.ZERO, BigDecimal::add)
                    var quality = event.meta.quality
                    if (unknownQty.signum() > 0) quality = quality.with(QualityReason.UNKNOWN_COST)
                    if (proceeds == null) quality = quality.with(QualityReason.UNKNOWN_COST)
                    if (event.meta.businessDate == null) quality = quality.with(QualityReason.UNKNOWN_DATE)
                    realized += RealizedGain(
                        sellEventId = event.id,
                        key = key,
                        businessDate = event.meta.businessDate,
                        quantity = event.quantity,
                        proceeds = proceeds,
                        costBasisKnown = costKnown.roundToPaisa(),
                        unknownCostQuantity = unknownQty.norm(),
                        gain = if (proceeds != null && unknownQty.signum() == 0)
                            (proceeds - costKnown).roundToPaisa() else null,
                        consumptions = consumptions,
                        quality = quality,
                    )
                }
                is TransferOut -> {
                    val consumptions = consume(event, key, event.quantity, proceeds = null)
                    transfersOut += TransferOutRecord(
                        event.id, key, event.meta.businessDate, event.quantity, consumptions,
                    )
                }
                is Split -> applyCorporateAction(event, event.factor)
                is Bonus -> applyCorporateAction(event, event.factor)
                is Dividend -> {
                    income = income.copy(dividends = income.dividends + event.amount.amount)
                    val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                    incomeByKey[key] = cur.copy(dividends = cur.dividends + event.amount.amount)
                }
                is Interest -> {
                    income = income.copy(interest = income.interest + event.amount.amount)
                    val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                    incomeByKey[key] = cur.copy(interest = cur.interest + event.amount.amount)
                }
                is Fee -> {
                    // Standalone fees do not adjust lot cost basis (buy/sell fees
                    // are already inside resolved cost/proceeds when supplied).
                    income = income.copy(fees = income.fees + event.amount.amount)
                    val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                    incomeByKey[key] = cur.copy(fees = cur.fees + event.amount.amount)
                }
                is Reversal -> Unit // excluded by effectiveEventsOf; unreachable
            }
        }

        val holdings = lotsByKey.entries
            .mapNotNull { (key, queue) ->
                val open = queue.filter { it.quantity.signum() > 0 }
                if (open.isEmpty()) return@mapNotNull null
                val quantity = open.fold(BigDecimal.ZERO) { acc, l -> acc + l.quantity }.norm()
                val knownLots = open.filter { it.totalCost != null }
                val knownQty = knownLots.fold(BigDecimal.ZERO) { acc, l -> acc + l.quantity }.norm()
                val unknownQty = (quantity - knownQty).norm()
                val investedKnown = knownLots.fold(BigDecimal.ZERO) { acc, l -> acc + l.totalCost!! }
                    .roundToPaisa()
                var quality = open.fold(DataQuality.COMPLETE) { acc, l -> acc.merge(l.quality) }
                if (unknownQty.signum() > 0) quality = quality.with(QualityReason.UNKNOWN_COST)
                Holding(
                    key = key,
                    quantity = quantity,
                    investedKnown = investedKnown,
                    knownCostQuantity = knownQty,
                    unknownCostQuantity = unknownQty,
                    totalInvested = if (unknownQty.signum() == 0) investedKnown else null,
                    avgCost = if (unknownQty.signum() == 0 && quantity.signum() > 0)
                        investedKnown.divide(quantity, 8, RoundingMode.HALF_UP) else null,
                    avgCostKnownPortion = if (knownQty.signum() > 0)
                        investedKnown.divide(knownQty, 8, RoundingMode.HALF_UP) else null,
                    lots = open.map { it.snapshot() },
                    quality = quality,
                )
            }
            .sortedWith(compareBy({ it.key.accountId.toString() }, { it.key.instrumentId.toString() }))

        // Closed = sold (at least one Sell) and no open quantity left for
        // that exact key. Corporate actions after closing matched no lots
        // and already raised CORPORATE_ACTION_UNAPPLIED above; a later
        // buy reopens the key, so it drops out of this list naturally.
        val openKeys = holdings.map { it.key }.toSet()
        val closedPositions = realized
            .groupBy { it.key }
            .filterKeys { it !in openKeys }
            .map { (key, gains) ->
                val dates = gains.mapNotNull { it.businessDate }
                ClosedPosition(
                    key = key,
                    quantitySold = gains.fold(BigDecimal.ZERO) { acc, g -> acc + g.quantity }
                        .norm(),
                    proceeds = if (gains.all { it.proceeds != null }) {
                        gains.mapNotNull { it.proceeds }
                            .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                    } else {
                        null
                    },
                    costBasisKnown = gains.fold(BigDecimal.ZERO) { acc, g ->
                        acc + g.costBasisKnown
                    }.roundToPaisa(),
                    unknownCostQuantity = gains.fold(BigDecimal.ZERO) { acc, g ->
                        acc + g.unknownCostQuantity
                    }.norm(),
                    realisedGain = if (gains.all { it.gain != null }) {
                        gains.mapNotNull { it.gain }
                            .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                    } else {
                        null
                    },
                    sellCount = gains.size,
                    firstSellDate = dates.minOrNull(),
                    lastSellDate = dates.maxOrNull(),
                    quality = gains.fold(DataQuality.COMPLETE) { acc, g ->
                        acc.merge(g.quality)
                    },
                )
            }
            .sortedWith(
                compareByDescending<ClosedPosition> { it.lastSellDate }
                    .thenBy { it.key.accountId.toString() }
                    .thenBy { it.key.instrumentId.toString() },
            )

        return ProjectionResult(
            holdings = holdings,
            closedPositions = closedPositions,
            realizedGains = realized,
            transfersOut = transfersOut,
            income = income,
            incomeByKey = incomeByKey,
            issues = issues,
            appliedEvents = effective,
        )
    }
}
