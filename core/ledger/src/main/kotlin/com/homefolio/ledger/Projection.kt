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

/** Canonical FIFO/holding identity is account+instrument only. [personId] is
 * metadata (the single attributed person, or null when mixed/unattributed);
 * it never splits the FIFO queue. */
data class HoldingKey(val accountId: UUID, val instrumentId: UUID, val personId: UUID? = null) {
    val canonical: HoldingKey get() = if (personId == null) this else copy(personId = null)
}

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
    /** Person attribution of this lot (metadata; FIFO key ignores it). */
    val personId: UUID? = null,
    /** Latest split date affecting this lot, if any (tax term/grandfathering). */
    val splitDate: LocalDate? = null,
    /** True for a nil-cost bonus lot credited on [acquiredDate]. */
    val isBonusLot: Boolean = false,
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
    val personId: UUID? = null,
    val splitDate: LocalDate? = null,
    val isBonusLot: Boolean = false,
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
    /** Income/fee events in a non-INR currency, excluded above (no FX model). */
    val nonInrEventCount: Int = 0,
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
    /** Events excluded because a person scope cannot attribute them (personId null). */
    val unattributedExcludedCount: Int = 0,
) {
    fun holding(key: HoldingKey): Holding? = holdings.firstOrNull { it.key.canonical == key.canonical }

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
    var originalQuantity: BigDecimal,
    var totalCost: BigDecimal?,
    val quality: DataQuality,
    val personId: UUID? = null,
    var splitDate: LocalDate? = null,
    val isBonusLot: Boolean = false,
) {
    /** Cost when the lot opened; paisa allocations across partial disposals
     *  must sum back to this (rounded), with the residual on the last slice. */
    /** FIFO queue position key (acquisition date; see addLot). */
    var fifoDate: LocalDate = LocalDate.MAX
    val initialTotalCost: BigDecimal? = totalCost
    var allocatedCostBasis: BigDecimal = BigDecimal.ZERO

    fun snapshot(): Lot = Lot(
        sourceEventId, key, acquiredDate, quantity.norm(), originalQuantity,
        totalCost?.roundToPaisa(), quality, personId, splitDate, isBonusLot,
    )
}

private data class Slice(
    val lot: MutableLot?,
    val quantity: BigDecimal,
    val cost: BigDecimal?,
    val isFinalTake: Boolean,
)

private fun BigDecimal.norm(): BigDecimal =
    if (signum() == 0) BigDecimal.ZERO else stripTrailingZeros()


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
        undated: UndatedEventPolicy = UndatedEventPolicy.INCLUDE,
        /** Instruments traded in whole units (equity/ETF): bonus credit floors. */
        wholeUnitInstrumentIds: Set<UUID> = emptySet(),
    ): ProjectionResult {
        // Person scope excludes unattributed (personId == null) events: tax must
        // never guess which PAN an event belongs to.
        val unattributedExcluded = if (scope is PanScope.PersonScope)
            events.count { it.meta.personId == null } else 0
        val scoped = events.filter { scope.includes(it.meta.personId) }
        val effective = effectiveEventsOf(scoped, asOf, undated)

        val lotsByKey = linkedMapOf<HoldingKey, ArrayDeque<MutableLot>>()
        val realized = mutableListOf<RealizedGain>()
        val transfersOut = mutableListOf<TransferOutRecord>()
        val issues = mutableListOf<ProjectionIssue>()
        var income = IncomeSummary()
        val incomeByKey = mutableMapOf<HoldingKey, IncomeSummary>()

        fun keyOf(e: LedgerEvent) = HoldingKey(e.meta.accountId, e.meta.instrumentId)

        fun addLot(e: LedgerEvent, qty: BigDecimal, totalCost: BigDecimal?, acquired: LocalDate?,
                   personId: UUID? = e.meta.personId, isBonusLot: Boolean = false,
                   sourceEventId: UUID = e.id) {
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
            // FIFO is by acquisition date, not arrival: a TransferIn /
            // OpeningLot carrying an earlier acquiredDate (gift, demat
            // transfer, snapshot of an old holding) must be consumed
            // before a younger buy already in the queue. Undated opening
            // lots are pre-existing (first); other undated lots keep
            // arrival order at the back — unknown is not guessed oldest.
            val queue = lotsByKey.getOrPut(key) { ArrayDeque() }
            val sortDate = acquired
                ?: if (e is OpeningLot) LocalDate.MIN else LocalDate.MAX
            val insertAt = queue.indexOfFirst { it.fifoDate > sortDate }
            val lot = MutableLot(sourceEventId, key, acquired, qty, qty, totalCost, quality,
                personId = personId, isBonusLot = isBonusLot)
                .also { it.fifoDate = sortDate }
            if (insertAt < 0) queue.addLast(lot) else queue.add(insertAt, lot)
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
            // lot, qty, cost, isFinalTakeOfLot
            val slices = mutableListOf<Slice>()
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
                val isFinalTake = lot.quantity.signum() == 0
                if (isFinalTake) queue.removeFirst()
                slices += Slice(lot, take, cost, isFinalTake)
                remaining -= take
            }
            if (remaining.signum() > 0) {
                issues += ProjectionIssue(e.id, QualityReason.OVERSOLD,
                    "disposal of $quantity exceeds open lots by $remaining; excess treated as unknown cost")
                slices += Slice(null, remaining, null, isFinalTake = false)
            }
            var allocated = BigDecimal.ZERO
            return slices.mapIndexed { index, slice ->
                val (lot, qty, cost) = slice
                val proceedsSlice = proceeds?.let { total ->
                    if (index == slices.lastIndex) (total - allocated).roundToPaisa()
                    else total.multiply(qty).divide(quantity, 2, RoundingMode.HALF_UP)
                        .also { allocated += it }
                }
                // Paisa-exact allocation: intermediate slices round to
                // paisa; the slice that exhausts a lot takes the residual
                // so allocations sum to the lot's rounded total cost
                // (e.g. cost 100 over 3 units sold singly is
                // 33.33 + 33.33 + 33.34, never 99.99 in total).
                val costBasis = when {
                    cost == null || lot == null -> null
                    slice.isFinalTake && lot.initialTotalCost != null ->
                        lot.initialTotalCost.roundToPaisa() - lot.allocatedCostBasis
                    else -> cost.roundToPaisa()
                }?.also { lot?.allocatedCostBasis = (lot?.allocatedCostBasis ?: BigDecimal.ZERO) + it }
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
                    personId = lot?.personId,
                    splitDate = lot?.splitDate,
                    isBonusLot = lot?.isBonusLot ?: false,
                )
            }
        }

        /**
         * Split/bonus: quantity scales by numerator/denominator, total
         * cost is untouched. A corporate action is instrument-level: it
         * applies to every lot of the instrument in the account,
         * whatever person attribution the lots or the action carry
         * (a manual action recorded under the account owner must still
         * scale unattributed imported lots in that account).
         *
         * Quantities are cut to 12 decimals with the residual on the
         * last uneven lot of each queue, so lot quantities sum exactly
         * to the scaled total (10 + 20 shares at 1:3 are exactly 10,
         * and selling 10 leaves no 1e-7 oversell sliver).
         */
        fun applyCorporateAction(e: LedgerEvent, numerator: Int, denominator: Int) {
            val matched = lotsByKey.entries.filter { (key, queue) ->
                key.accountId == e.meta.accountId &&
                    key.instrumentId == e.meta.instrumentId && queue.isNotEmpty()
            }
            if (matched.isEmpty()) {
                issues += ProjectionIssue(e.id, QualityReason.CORPORATE_ACTION_UNAPPLIED,
                    "${e::class.simpleName} matched no open lots")
                return
            }
            val num = BigDecimal(numerator)
            val den = BigDecimal(denominator)
            for ((_, queue) in matched) {
                val totalQty = queue.fold(BigDecimal.ZERO) { acc, l -> acc + l.quantity }
                val target = totalQty.multiply(num)
                    .divide(den, 12, RoundingMode.HALF_UP)
                var allocated = BigDecimal.ZERO
                var lastUneven: MutableLot? = null
                for (lot in queue) {
                    val exactNumerator = lot.quantity.multiply(num)
                    val floored = exactNumerator.divide(den, 12, RoundingMode.FLOOR)
                    if (floored.multiply(den).compareTo(exactNumerator) != 0) {
                        lastUneven = lot
                    }
                    lot.quantity = floored
                    lot.originalQuantity = lot.originalQuantity.multiply(num)
                        .divide(den, 12, RoundingMode.HALF_UP).norm()
                    allocated += floored
                }
                val residual = target - allocated
                if (residual.signum() != 0) {
                    val rest = lastUneven ?: queue.last()
                    val adjusted = rest.quantity + residual
                    if (adjusted.signum() >= 0) rest.quantity = adjusted.norm()
                }
                queue.forEach { it.quantity = it.quantity.norm() }
            }
            if (e is Split) {
                val sd = e.meta.businessDate
                matched.forEach { (_, q) -> q.forEach { lot ->
                    if (sd != null && (lot.splitDate == null || sd.isAfter(lot.splitDate)))
                        lot.splitDate = sd
                } }
            }
        }

        /**
         * Bonus: a SEPARATE nil-cost lot per source lot, dated the credit
         * (business) date — cost is never spread over bonus units and the
         * original lot keeps its quantity/cost/date. Whole-unit
         * instruments floor the credited quantity per holding (fractional
         * entitlement is cash-settled by the issuer, not held); MF units
         * keep fractions. Unknown credit date stays null.
         */
        fun applyBonus(e: Bonus) {
            val matched = lotsByKey.entries.filter { (key, queue) ->
                key.accountId == e.meta.accountId &&
                    key.instrumentId == e.meta.instrumentId && queue.isNotEmpty()
            }
            if (matched.isEmpty()) {
                issues += ProjectionIssue(e.id, QualityReason.CORPORATE_ACTION_UNAPPLIED,
                    "Bonus matched no open lots")
                return
            }
            val whole = e.meta.instrumentId in wholeUnitInstrumentIds
            for ((key, queue) in matched) {
                // Per-person entitlement so attribution survives; flooring
                // is per holding (account+instrument+person).
                val byPerson = queue.groupBy { it.personId }
                for ((person, lots) in byPerson) {
                    val held = lots.fold(BigDecimal.ZERO) { a, l -> a + l.quantity }
                    var credit = held.multiply(BigDecimal(e.ratioNumerator))
                        .divide(BigDecimal(e.ratioDenominator), 12, RoundingMode.FLOOR)
                    if (whole) credit = credit.setScale(0, RoundingMode.FLOOR)
                    credit = credit.norm()
                    if (credit.signum() <= 0) {
                        if (held.signum() > 0) issues += ProjectionIssue(e.id,
                            QualityReason.CORPORATE_ACTION_UNAPPLIED,
                            "Bonus entitlement below one whole unit; fractional part is " +
                                "cash-settled by the issuer and not held")
                        continue
                    }
                    val lot = MutableLot(
                        sourceEventId = e.id, key = key,
                        acquiredDate = e.meta.businessDate,
                        quantity = credit, originalQuantity = credit,
                        totalCost = BigDecimal.ZERO,
                        quality = e.meta.quality.merge(
                            DataQuality.of(BigDecimal.ZERO, e.meta.businessDate)),
                        personId = person ?: e.meta.personId, isBonusLot = true,
                    ).also { it.fifoDate = e.meta.businessDate ?: LocalDate.MAX }
                    val insertAt = queue.indexOfFirst { it.fifoDate > lot.fifoDate }
                    if (insertAt < 0) queue.addLast(lot) else queue.add(insertAt, lot)
                }
            }
        }

        for (event in effective) {
            val key = keyOf(event)
            when (event) {
                is Buy -> addLot(
                    event, event.quantity,
                    if (event.totalCost.isNonInr() || event.fees.isNonInr()) null
                    else event.resolvedTotalCost.inrAmountOrNull(),
                    event.meta.businessDate,
                )
                is OpeningLot -> addLot(
                    event, event.quantity,
                    if (event.totalCost.isNonInr()) null
                    else event.resolvedTotalCost.inrAmountOrNull(),
                    event.acquiredDate, // unknown stays null; snapshot/business date never fabricated
                )
                is TransferIn -> addLot(
                    event, event.quantity,
                    if (event.totalCost.isNonInr()) null
                    else event.resolvedTotalCost.inrAmountOrNull(),
                    event.acquiredDate, // unknown stays null; snapshot/business date never fabricated
                )
                is Sell -> {
                    val proceeds = if (event.totalProceeds.isNonInr() || event.fees.isNonInr()) null
                    else event.resolvedProceeds.inrAmountOrNull()?.roundToPaisa()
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
                is Split -> applyCorporateAction(
                    event, event.ratioNumerator, event.ratioDenominator,
                )
                is Bonus -> applyBonus(event)
                is Dividend -> {
                    if (event.amount.isNonInr()) {
                        income = income.copy(nonInrEventCount = income.nonInrEventCount + 1)
                        issues += ProjectionIssue(event.id, QualityReason.UNKNOWN_COST,
                            "dividend in ${event.amount.currency} excluded from INR income; no FX rate is recorded")
                    } else {
                        income = income.copy(dividends = income.dividends + event.amount.amount)
                        val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                        incomeByKey[key] = cur.copy(dividends = cur.dividends + event.amount.amount)
                    }
                }
                is Interest -> {
                    if (event.amount.isNonInr()) {
                        income = income.copy(nonInrEventCount = income.nonInrEventCount + 1)
                        issues += ProjectionIssue(event.id, QualityReason.UNKNOWN_COST,
                            "interest in ${event.amount.currency} excluded from INR income; no FX rate is recorded")
                    } else {
                        income = income.copy(interest = income.interest + event.amount.amount)
                        val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                        incomeByKey[key] = cur.copy(interest = cur.interest + event.amount.amount)
                    }
                }
                is Fee -> {
                    // Standalone fees do not adjust lot cost basis (buy/sell fees
                    // are already inside resolved cost/proceeds when supplied).
                    if (event.amount.isNonInr()) {
                        income = income.copy(nonInrEventCount = income.nonInrEventCount + 1)
                        issues += ProjectionIssue(event.id, QualityReason.UNKNOWN_COST,
                            "fee in ${event.amount.currency} excluded from INR fees; no FX rate is recorded")
                    } else {
                        income = income.copy(fees = income.fees + event.amount.amount)
                        val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                        incomeByKey[key] = cur.copy(fees = cur.fees + event.amount.amount)
                    }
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
                val persons = open.map { it.personId }.distinct()
                Holding(
                    key = key.copy(personId = persons.singleOrNull()),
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
        val openKeys = holdings.map { it.key.canonical }.toSet()
        val closedPositions = realized
            .groupBy { it.key }
            .filterKeys { it.canonical !in openKeys }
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
            unattributedExcludedCount = unattributedExcluded,
        )
    }
}
