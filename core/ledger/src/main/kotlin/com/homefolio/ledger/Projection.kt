package com.homefolio.ledger

import com.homefolio.model.AccountType
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.EventSource
import com.homefolio.model.Money
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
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

/** Chavanni HELD_UNITS_MIN: merged units at/below this are dust, not a holding. */
val HELD_UNITS_MIN: BigDecimal = BigDecimal("0.0001")

/**
 * Same-day intraday (speculative) matched slice, Chavanni
 * `SpeculativeMatch`: matched units never touch older lots and never
 * become a lot. HF amounts are the resolved totals (buy cost incl.
 * charges / sell proceeds net of charges), so [gain] is
 * sellAmount - buyAmount with fees NOT subtracted again; Chavanni
 * splits amount/fees/STT separately — HF has no STT field, so the
 * fee slices here are informational splits of the recorded fees.
 * Null money = unknown, never zero.
 */
data class SpeculativeMatch(
    val buyEventId: UUID,
    val sellEventId: UUID,
    val accountId: UUID,
    val instrumentId: UUID,
    val personId: UUID?,
    val tradeDate: LocalDate,
    val quantity: BigDecimal,
    val buyAmount: BigDecimal?,
    val buyFees: BigDecimal?,
    val sellAmount: BigDecimal?,
    val sellFees: BigDecimal?,
) {
    val gain: BigDecimal?
        get() = if (buyAmount != null && sellAmount != null) sellAmount - buyAmount else null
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
    /** Account the consumed lot actually sat in (differs from the
     *  disposal's account only under PAN pooling). Null = oversold
     *  excess, which sat in no account. */
    val accountId: UUID? = null,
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
    /** Same-day intraday matches, kept out of FIFO entirely. */
    val speculativeMatches: List<SpeculativeMatch> = emptyList(),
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
     *  (remaining-balance order, see allocatePaisa) must sum back to this
     *  (rounded) once the lot is exhausted. */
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
        /**
         * Equity/ETF instruments eligible for same-day intraday
         * netting (Chavanni match_same_day_trades). Empty = no
         * netting; mutual funds/SGBs must never be passed here.
         */
        intradayInstrumentIds: Set<UUID> = emptySet(),
        /**
         * Instrument/account facts (sets + account owners/types).
         * Unioned with the explicit sets above, which stay for
         * callers/tests that pass them directly. Every app call
         * site passes a context built by [ProjectionContext.from]
         * so no view replays a different projection.
         */
        context: ProjectionContext = ProjectionContext(),
    ): ProjectionResult {
        val wholeUnitIds = wholeUnitInstrumentIds + context.wholeUnitInstrumentIds
        val intradayIds = intradayInstrumentIds + context.intradayInstrumentIds
        fun effectivePersonId(event: LedgerEvent): UUID? =
            context.effectivePersonId(event)
        // Replay-then-filter (Chavanni replay_lots + owner_pan lot
        // filter): FIFO always replays the whole ledger, so a split
        // recorded under one person scales every lot in the account
        // and a disposal consumes the true oldest lots; a person
        // scope then keeps only that person's lots/slices. Filtering
        // events by person BEFORE replay (the old behaviour) broke
        // both. Unattributed lots/slices belong to no person scope:
        // tax must never guess which PAN they belong to.
        val unattributedExcluded = if (scope is PanScope.PersonScope)
            events.count { effectivePersonId(it) == null } else 0
        val (effective, speculativeMatches) = matchSameDayTrades(
            effectiveEventsOf(events, asOf, undated), intradayIds, context,
        )

        val lotsByKey = linkedMapOf<HoldingKey, ArrayDeque<MutableLot>>()
        val realized = mutableListOf<RealizedGain>()
        val transfersOut = mutableListOf<TransferOutRecord>()
        val issues = mutableListOf<ProjectionIssue>()
        var income = IncomeSummary()
        val incomeByKey = mutableMapOf<HoldingKey, IncomeSummary>()

        fun keyOf(e: LedgerEvent) = HoldingKey(e.meta.accountId, e.meta.instrumentId)

        fun addLot(e: LedgerEvent, qty: BigDecimal, totalCost: BigDecimal?, acquired: LocalDate?,
                   personId: UUID? = effectivePersonId(e), isBonusLot: Boolean = false,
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
         * Cost and [proceeds] are allocated slice by slice from the
         * REMAINING balance (Chavanni `_allocate_paisa`, engine.py:1918):
         * each partial take is `to_paisa(remaining * take / remainingQty)`
         * and the remaining balance drops by that paisa-rounded part, so
         * the residual paisa lands where the oracle puts it — cost 100
         * over 3 units sold singly is 33.33 + 33.34 + 33.33, NOT
         * 33.33 + 33.33 + 33.34 (residual-on-last-slice). The slice that
         * exhausts a lot / the disposal takes the exact remainder.
         */
        fun consume(
            e: LedgerEvent,
            key: HoldingKey,
            quantity: BigDecimal,
            proceeds: BigDecimal?,
        ): List<LotConsumption> {
            // PAN/linked pooling (Chavanni issue #14): a disposal of
            // a demat security draws its own account's lots first,
            // then the same person's lots of the same instrument in
            // other demat accounts — the CAS demat debit and the
            // broker tradebook buy are the same shares under one
            // PAN, so an own-account shortfall is not an oversell
            // while the PAN still holds the units. Never across
            // people, never for MF folios (not in the pooled set),
            // never from the account a transfer is moving TO.
            // FIFO stays per account queue, in account order after
            // the disposal's own account (Chavanni source_aids).
            val owner = context.accountOwnerByAccountId[e.meta.accountId]
            val pooledQueues: List<ArrayDeque<MutableLot>> =
                if (owner != null &&
                    e.meta.instrumentId in context.pooledInstrumentIds &&
                    context.accountTypeByAccountId[e.meta.accountId] == AccountType.DEMAT
                ) {
                    lotsByKey.entries
                        .filter { (otherKey, _) ->
                            otherKey.instrumentId == e.meta.instrumentId &&
                                otherKey.accountId != e.meta.accountId &&
                                otherKey.accountId !=
                                (e as? TransferOut)?.toAccountId &&
                                context.accountOwnerByAccountId[otherKey.accountId] == owner &&
                                context.accountTypeByAccountId[otherKey.accountId] ==
                                AccountType.DEMAT
                        }
                        .sortedBy { it.key.accountId.toString() }
                        .map { it.value }
                } else {
                    emptyList()
                }
            val queues = listOf(lotsByKey[key] ?: ArrayDeque()) + pooledQueues
            // lot, qty, cost, isFinalTakeOfLot
            val slices = mutableListOf<Slice>()
            var remaining = quantity
            for (queue in queues) {
                while (remaining.signum() > 0 && queue.isNotEmpty()) {
                    val lot = queue.first()
                    val take = minOf(lot.quantity, remaining)
                    // Chavanni _allocate_cost_and_fees on the combined
                    // cost+fees pool (HF totalCost is incl. charges):
                    // total_take = _allocate_paisa(rem_cost + rem_fees,
                    // take, remaining_units); a full take is the exact
                    // remaining balance.
                    val cost = lot.totalCost?.let { total ->
                        allocatePaisa(total, take, lot.quantity)
                    }
                    if (lot.totalCost != null && cost != null) {
                        lot.totalCost = lot.totalCost!! - cost
                    }
                    lot.quantity -= take
                    val isFinalTake = lot.quantity.signum() == 0
                    if (isFinalTake) queue.removeFirst()
                    slices += Slice(lot, take, cost, isFinalTake)
                    remaining -= take
                }
            }
            if (remaining.signum() > 0) {
                issues += ProjectionIssue(e.id, QualityReason.OVERSOLD,
                    "disposal of $quantity exceeds open lots by $remaining; excess treated as unknown cost")
                slices += Slice(null, remaining, null, isFinalTake = false)
            }
            // Proceeds follow the same remaining-balance rule
            // (engine.py:7984-7994): while qty_to_close remains, each
            // slice is _allocate_paisa(sale_amt_rem, take, qty_to_close)
            // and both remainders drop; the slice that closes the
            // disposal takes the exact sale_amt_rem left (an oversold
            // excess slice therefore carries the leftover proceeds,
            // as the oracle's unmatched disposal does). KNOWN
            // DIVERGENCE: HF proceeds are net of charges, so the one
            // net pool is allocated where the oracle allocates
            // gross/fees/STT as three separate pools — totals agree,
            // the residual paisa can land on a different slice. HF
            // has no gross/STT representation yet; pinned exactly in
            // KnownDivergencesTest + core/ledger README, not
            // half-fixed here. A sub-paisa proceeds total is also
            // rounded to the paisa before this allocation (Sell
            // branch), where the oracle's closing slice keeps the
            // exact sub-paisa remainder — same pin.
            var proceedsRemaining = proceeds
            var qtyToClose = quantity
            return slices.map { slice ->
                val (lot, qty, cost) = slice
                val proceedsSlice = proceedsRemaining?.let { rem ->
                    val part = if (qty.compareTo(qtyToClose) == 0) rem
                    else allocatePaisa(rem, qty, qtyToClose)
                    proceedsRemaining = rem - part
                    part
                }
                qtyToClose -= qty
                // Cost slices are already paisa-allocated from the
                // remaining balance above. KNOWN DIVERGENCE: a
                // sub-paisa initial lot total leaves the oracle's
                // exhausting slice sub-paisa (exact remaining cost,
                // e.g. 3.33 + 3.34 + 3.334 = 10.004); here it takes
                // the residual against the lot's paisa-rounded total
                // so allocations sum to that exactly (3.33 + 3.34 +
                // 3.33 = 10.00). Pinned in KnownDivergencesTest +
                // core/ledger README. For a paisa lot total this is
                // the oracle order (cost 100 over 3 units sold
                // singly: 33.33 + 33.34 + 33.33, never 99.99).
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
                    // Oversold excess has no lot: it belongs to the
                    // disposal's account owner, else the disposal's
                    // attributed person, else nobody — the same
                    // account-owner rule as every other slice, so it
                    // lands in that person's tax (or the visible
                    // unattributed bucket) instead of vanishing.
                    personId = if (lot != null) lot.personId else effectivePersonId(e),
                    splitDate = lot?.splitDate,
                    isBonusLot = lot?.isBonusLot ?: false,
                    accountId = lot?.key?.accountId,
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
            val whole = e.meta.instrumentId in wholeUnitIds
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
                        personId = person ?: effectivePersonId(e), isBonusLot = true,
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
                is DividendReinvest -> {
                    // Buy-like lot at reinvest cost (oracle
                    // ACQUISITION_EVENTS) AND dividend income
                    // (income.py:52): the dividend bought units
                    // instead of leaving as cash.
                    val nonInr = event.totalCost.isNonInr() ||
                        event.fees.isNonInr()
                    addLot(
                        event, event.quantity,
                        if (nonInr) null
                        else event.resolvedTotalCost.inrAmountOrNull(),
                        event.meta.businessDate,
                    )
                    val dividend = event.dividendAmount
                    if (nonInr) {
                        income = income.copy(
                            nonInrEventCount = income.nonInrEventCount + 1,
                        )
                        issues += ProjectionIssue(
                            event.id, QualityReason.UNKNOWN_COST,
                            "reinvested dividend in " +
                                "${(event.totalCost ?: event.fees)?.currency} " +
                                "excluded from INR income and lot cost; " +
                                "no FX rate is recorded",
                        )
                    } else if (dividend != null &&
                        dividend.amount.signum() > 0
                    ) {
                        income = income.copy(
                            dividends = income.dividends + dividend.amount,
                        )
                        val cur = incomeByKey.getOrDefault(key, IncomeSummary())
                        incomeByKey[key] = cur.copy(
                            dividends = cur.dividends + dividend.amount,
                        )
                    }
                }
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

        val familyHoldings = lotsByKey.entries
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

        // Replay-then-filter: a person scope keeps only that person's
        // lots and consumption slices from the whole-ledger replay.
        // Attribution is the account-owner rule (see
        // ProjectionContext): with account owners known, every lot
        // in an account belongs to its owner, so person scopes
        // partition the family replay and sum back to it. Without
        // an owner, the event's attributed person stands; with
        // neither, the lot/slice is unattributed and belongs to
        // no person scope (tax shows it in its own bucket).
        val personScope = scope as? PanScope.PersonScope
        val holdings: List<Holding>
        val scopedRealized: List<RealizedGain>
        val scopedTransfers: List<TransferOutRecord>
        val scopedIncome: IncomeSummary
        val scopedIncomeByKey: Map<HoldingKey, IncomeSummary>
        val scopedIssues: List<ProjectionIssue>
        val scopedApplied: List<LedgerEvent>
        val scopedSpeculative: List<SpeculativeMatch>
        if (personScope == null) {
            holdings = familyHoldings
            scopedRealized = realized
            scopedTransfers = transfersOut
            scopedIncome = income
            scopedIncomeByKey = incomeByKey
            scopedIssues = issues
            scopedApplied = effective
            scopedSpeculative = speculativeMatches
        } else {
            val pid = personScope.personId
            holdings = familyHoldings.mapNotNull { holding ->
                val own = holding.lots.filter { it.personId == pid }
                if (own.isEmpty()) return@mapNotNull null
                val quantity = own.fold(BigDecimal.ZERO) { a, l -> a + l.quantityRemaining }.norm()
                val known = own.filter { it.totalCostRemaining != null }
                val knownQty = known.fold(BigDecimal.ZERO) { a, l -> a + l.quantityRemaining }.norm()
                val unknownQty = (quantity - knownQty).norm()
                val investedKnown = known.fold(BigDecimal.ZERO) { a, l -> a + l.totalCostRemaining!! }
                    .roundToPaisa()
                var quality = own.fold(DataQuality.COMPLETE) { a, l -> a.merge(l.quality) }
                if (unknownQty.signum() > 0) quality = quality.with(QualityReason.UNKNOWN_COST)
                Holding(
                    key = holding.key.copy(personId = pid),
                    quantity = quantity,
                    investedKnown = investedKnown,
                    knownCostQuantity = knownQty,
                    unknownCostQuantity = unknownQty,
                    totalInvested = if (unknownQty.signum() == 0) investedKnown else null,
                    avgCost = if (unknownQty.signum() == 0 && quantity.signum() > 0)
                        investedKnown.divide(quantity, 8, RoundingMode.HALF_UP) else null,
                    avgCostKnownPortion = if (knownQty.signum() > 0)
                        investedKnown.divide(knownQty, 8, RoundingMode.HALF_UP) else null,
                    lots = own,
                    quality = quality,
                )
            }
            scopedRealized = realized.mapNotNull { gain ->
                val own = gain.consumptions.filter { it.personId == pid }
                if (own.isEmpty()) return@mapNotNull null
                val unknownQty = own.filter { it.costBasis == null }
                    .fold(BigDecimal.ZERO) { a, c -> a + c.quantity }
                val costKnown = own.mapNotNull { it.costBasis }
                    .fold(BigDecimal.ZERO, BigDecimal::add)
                val proceeds = if (own.all { it.proceedsAllocated != null }) {
                    own.mapNotNull { it.proceedsAllocated }
                        .fold(BigDecimal.ZERO, BigDecimal::add).roundToPaisa()
                } else {
                    null
                }
                gain.copy(
                    quantity = own.fold(BigDecimal.ZERO) { a, c -> a + c.quantity }.norm(),
                    proceeds = proceeds,
                    costBasisKnown = costKnown.roundToPaisa(),
                    unknownCostQuantity = unknownQty.norm(),
                    gain = if (proceeds != null && unknownQty.signum() == 0)
                        (proceeds - costKnown).roundToPaisa() else null,
                    consumptions = own,
                )
            }
            scopedTransfers = transfersOut.mapNotNull { record ->
                val own = record.consumptions.filter { it.personId == pid }
                if (own.isEmpty()) return@mapNotNull null
                record.copy(
                    quantity = own.fold(BigDecimal.ZERO) { a, c -> a + c.quantity }.norm(),
                    consumptions = own,
                )
            }
            // Income does not interact with FIFO; scope it directly.
            var inc = IncomeSummary()
            val incByKey = mutableMapOf<HoldingKey, IncomeSummary>()
            for (event in effective) {
                if (effectivePersonId(event) != pid) continue
                val k = keyOf(event)
                when (event) {
                    is Dividend -> if (event.amount.isNonInr()) {
                        inc = inc.copy(nonInrEventCount = inc.nonInrEventCount + 1)
                    } else {
                        inc = inc.copy(dividends = inc.dividends + event.amount.amount)
                        val cur = incByKey.getOrDefault(k, IncomeSummary())
                        incByKey[k] = cur.copy(dividends = cur.dividends + event.amount.amount)
                    }
                    is DividendReinvest -> {
                        val dividend = event.dividendAmount
                        if (event.totalCost.isNonInr() ||
                            event.fees.isNonInr()
                        ) {
                            inc = inc.copy(
                                nonInrEventCount = inc.nonInrEventCount + 1,
                            )
                        } else if (dividend != null &&
                            dividend.amount.signum() > 0
                        ) {
                            inc = inc.copy(
                                dividends = inc.dividends + dividend.amount,
                            )
                            val cur = incByKey.getOrDefault(k, IncomeSummary())
                            incByKey[k] = cur.copy(
                                dividends = cur.dividends + dividend.amount,
                            )
                        }
                    }
                    is Interest -> if (event.amount.isNonInr()) {
                        inc = inc.copy(nonInrEventCount = inc.nonInrEventCount + 1)
                    } else {
                        inc = inc.copy(interest = inc.interest + event.amount.amount)
                        val cur = incByKey.getOrDefault(k, IncomeSummary())
                        incByKey[k] = cur.copy(interest = cur.interest + event.amount.amount)
                    }
                    is Fee -> if (event.amount.isNonInr()) {
                        inc = inc.copy(nonInrEventCount = inc.nonInrEventCount + 1)
                    } else {
                        inc = inc.copy(fees = inc.fees + event.amount.amount)
                        val cur = incByKey.getOrDefault(k, IncomeSummary())
                        incByKey[k] = cur.copy(fees = cur.fees + event.amount.amount)
                    }
                    else -> Unit
                }
            }
            scopedIncome = inc
            scopedIncomeByKey = incByKey
            val eventById = effective.associateBy { it.id }
            scopedIssues = issues.filter { issue ->
                val event = issue.eventId?.let { eventById[it] }
                // Corporate actions are instrument-level; their issues
                // stay visible to every person holding the instrument.
                event is Split || event is Bonus ||
                    (event != null && effectivePersonId(event) == pid)
            }
            scopedApplied = effective.filter { effectivePersonId(it) == pid }
            scopedSpeculative = speculativeMatches.filter { it.personId == pid }
        }

        // Closed = sold (at least one Sell) and no open quantity left for
        // that exact key. Corporate actions after closing matched no lots
        // and already raised CORPORATE_ACTION_UNAPPLIED above; a later
        // buy reopens the key, so it drops out of this list naturally.
        val openKeys = holdings.map { it.key.canonical }.toSet()
        val closedPositions = scopedRealized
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
            realizedGains = scopedRealized,
            transfersOut = scopedTransfers,
            income = scopedIncome,
            incomeByKey = scopedIncomeByKey,
            issues = scopedIssues,
            appliedEvents = scopedApplied,
            unattributedExcludedCount = unattributedExcluded,
            speculativeMatches = scopedSpeculative,
        )
    }
}

/**
 * Chavanni `to_paisa` (core/rounding.py): strip division noise below
 * 1e-12 first (quantize 1E-12 HALF_UP), then round to paise HALF_UP,
 * so an exact half paisa rounds the same whatever order the sales
 * behind it came in. [roundToPaisa] alone is only the second step.
 */
private fun BigDecimal.toPaisa(): BigDecimal =
    setScale(12, RoundingMode.HALF_UP).roundToPaisa()

/**
 * Chavanni `_allocate_paisa` (ledger/engine.py:1918), transliterated:
 * allocate a pro-rata share of [remaining] for [take] of [totalQty],
 * rounded to paise and clamped by sign. A take covering the whole
 * remaining quantity returns [remaining] exactly. Callers subtract
 * the returned part from their remaining balance, so the next slice
 * allocates from what is actually left — that recursion is what
 * places the residual paisa on the oracle's slice.
 */
private fun allocatePaisa(
    remaining: BigDecimal,
    take: BigDecimal,
    totalQty: BigDecimal,
): BigDecimal {
    if (remaining.signum() == 0 || take.signum() <= 0 || totalQty.signum() <= 0) {
        return BigDecimal.ZERO
    }
    if (take >= totalQty) return remaining
    val part = remaining.multiply(take)
        .divide(totalQty, 12, RoundingMode.HALF_UP)
        .toPaisa()
    return if (remaining.signum() > 0) {
        minOf(remaining, maxOf(BigDecimal.ZERO, part))
    } else {
        maxOf(remaining, minOf(BigDecimal.ZERO, part))
    }
}

/**
 * Chavanni `_split_fill_value` (moves.py): split a fill amount/fee
 * across slices by quantity, losing no paise. Every slice except the
 * last is rounded to paise (Python Decimal quantize default,
 * HALF_EVEN); the last slice takes the rounding difference.
 * Null total (unknown cost/proceeds) splits to all-null.
 */
private fun splitFillValue(total: BigDecimal?, sliceUnits: List<BigDecimal>): List<BigDecimal?> {
    if (sliceUnits.isEmpty()) return emptyList()
    if (total == null) return sliceUnits.map { null }
    if (sliceUnits.size == 1) return listOf(total)
    val totalQty = sliceUnits.fold(BigDecimal.ZERO, BigDecimal::add)
    val out = mutableListOf<BigDecimal?>()
    var allocated = BigDecimal.ZERO
    for (units in sliceUnits.dropLast(1)) {
        val part = total.multiply(units)
            .divide(totalQty, 2, RoundingMode.HALF_EVEN)
        out += part
        allocated += part
    }
    out += total - allocated
    return out
}

private data class FillRemainder(
    val units: BigDecimal,
    val amount: BigDecimal?,
    val fees: BigDecimal?,
)

/**
 * Chavanni `match_same_day_trades` (engine.py:3595), transliterated:
 * for one account, one equity/ETF instrument and one trade date, the
 * day's BUY and SELL fills match up to the smaller total quantity,
 * whatever their order. Matched units are speculative and never
 * touch older lots or become a lot; only the net remainder goes
 * through FIFO (net sell consumes oldest lots, net buy becomes a
 * lot at the day's remaining buy cost). Never across accounts.
 * Earliest fills on each side match first, so when buys exceed
 * sells the latest buy fill(s) become the new lot.
 *
 * HF divergences, flagged: (1) depository rows are identified by
 * source CAS_IMPORT/OPENING_BALANCE — HF has no depository detail
 * marker; (2) fill order within a day is recordedAt/id (HF has no
 * execution time); (3) amounts are resolved totals incl./net of
 * charges and there is no STT split (no STT field); (4) a fill with
 * unknown cost/proceeds still nets by quantity, with null amounts;
 * (5) a group containing a non-INR amount is not netted (no FX).
 */
private fun matchSameDayTrades(
    effective: List<LedgerEvent>,
    intradayInstrumentIds: Set<UUID>,
    context: ProjectionContext = ProjectionContext(),
): Pair<List<LedgerEvent>, List<SpeculativeMatch>> {
    if (intradayInstrumentIds.isEmpty()) return effective to emptyList()

    fun isDepositoryRow(event: LedgerEvent): Boolean =
        event.meta.source == EventSource.CAS_IMPORT ||
            event.meta.source == EventSource.OPENING_BALANCE

    val byDay = linkedMapOf<Triple<UUID, UUID, LocalDate>, MutableList<LedgerEvent>>()
    for (event in effective) {
        val date = event.meta.businessDate ?: continue
        if (event.meta.instrumentId !in intradayInstrumentIds) continue
        if ((event is Buy || event is Sell) && !isDepositoryRow(event)) {
            byDay.getOrPut(Triple(event.meta.accountId, event.meta.instrumentId, date)) {
                mutableListOf()
            } += event
        }
    }

    val matches = mutableListOf<SpeculativeMatch>()
    val remainders = mutableMapOf<UUID, FillRemainder>()

    val sortedGroups = byDay.entries.sortedWith(
        compareBy({ it.key.third }, { it.key.first.toString() }, { it.key.second.toString() }),
    )
    for ((groupKey, dayEvents) in sortedGroups) {
        val (accountId, instrumentId, day) = groupKey
        // Effective order within each side (recordedAt, then id).
        val buys = dayEvents.filterIsInstance<Buy>()
        val sells = dayEvents.filterIsInstance<Sell>()
        if (buys.isEmpty() || sells.isEmpty()) continue
        val nonInr = buys.any { it.totalCost.isNonInr() || it.fees.isNonInr() } ||
            sells.any { it.totalProceeds.isNonInr() || it.fees.isNonInr() }
        if (nonInr) continue

        val totalBuy = buys.fold(BigDecimal.ZERO) { a, e -> a + e.quantity }
        val totalSell = sells.fold(BigDecimal.ZERO) { a, e -> a + e.quantity }
        val matchQty = minOf(totalBuy, totalSell)
        if (matchQty.signum() <= 0) continue

        fun matchedByFill(quantities: List<Pair<UUID, BigDecimal>>): Map<UUID, BigDecimal> {
            val out = linkedMapOf<UUID, BigDecimal>()
            var remaining = matchQty
            for ((id, qty) in quantities) {
                val take = minOf(qty, remaining)
                if (take.signum() > 0) out[id] = take
                remaining -= take
                if (remaining.signum() <= 0) break
            }
            return out
        }
        val buyMatch = matchedByFill(buys.map { it.id to it.quantity })
        val sellMatch = matchedByFill(sells.map { it.id to it.quantity })

        val buyIds = buys.map { it.id }.filter { it in buyMatch }
        val sellIds = sells.map { it.id }.filter { it in sellMatch }
        val buyById = buys.associateBy { it.id }
        val sellById = sells.associateBy { it.id }
        val pairs = mutableListOf<Triple<Buy, Sell, BigDecimal>>()
        var bi = 0
        var si = 0
        var buyLeft = buyMatch.getValue(buyIds[0])
        var sellLeft = sellMatch.getValue(sellIds[0])
        while (bi < buyIds.size && si < sellIds.size) {
            val units = minOf(buyLeft, sellLeft)
            pairs += Triple(buyById.getValue(buyIds[bi]), sellById.getValue(sellIds[si]), units)
            buyLeft -= units
            sellLeft -= units
            if (buyLeft.signum() <= 0) {
                bi++
                if (bi < buyIds.size) buyLeft = buyMatch.getValue(buyIds[bi])
            }
            if (sellLeft.signum() <= 0) {
                si++
                if (si < sellIds.size) sellLeft = sellMatch.getValue(sellIds[si])
            }
        }

        val buyParts = mutableMapOf<UUID, MutableList<Pair<Int, BigDecimal>>>()
        val sellParts = mutableMapOf<UUID, MutableList<Pair<Int, BigDecimal>>>()
        pairs.forEachIndexed { pairIdx, (buyEv, sellEv, units) ->
            buyParts.getOrPut(buyEv.id) { mutableListOf() } += pairIdx to units
            sellParts.getOrPut(sellEv.id) { mutableListOf() } += pairIdx to units
        }

        // Returns pairIdx -> (units, amount, fees); records remainders.
        fun allocateSide(
            fills: List<LedgerEvent>,
            parts: Map<UUID, List<Pair<Int, BigDecimal>>>,
            amountOf: (LedgerEvent) -> BigDecimal?,
            feesOf: (LedgerEvent) -> BigDecimal?,
            quantityOf: (LedgerEvent) -> BigDecimal,
        ): Map<Int, Triple<BigDecimal, BigDecimal?, BigDecimal?>> {
            val allocations = mutableMapOf<Int, Triple<BigDecimal, BigDecimal?, BigDecimal?>>()
            for (fill in fills) {
                val entries = parts[fill.id] ?: continue
                val sliceUnits = entries.map { it.second }.toMutableList()
                val delivered = quantityOf(fill) -
                    sliceUnits.fold(BigDecimal.ZERO, BigDecimal::add)
                if (delivered.signum() > 0) sliceUnits += delivered
                val amounts = splitFillValue(amountOf(fill), sliceUnits)
                val fees = splitFillValue(feesOf(fill), sliceUnits)
                entries.forEachIndexed { i, (pairIdx, units) ->
                    allocations[pairIdx] = Triple(units, amounts[i], fees[i])
                }
                remainders[fill.id] = if (delivered.signum() > 0) {
                    FillRemainder(delivered, amounts.last(), fees.last())
                } else {
                    FillRemainder(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)
                }
            }
            return allocations
        }

        val buyAlloc = allocateSide(
            buys, buyParts,
            amountOf = { (it as Buy).resolvedTotalCost.inrAmountOrNull() },
            feesOf = { (it as Buy).fees.inrAmountOrNull() },
            quantityOf = { (it as Buy).quantity },
        )
        val sellAlloc = allocateSide(
            sells, sellParts,
            amountOf = { (it as Sell).resolvedProceeds.inrAmountOrNull() },
            feesOf = { (it as Sell).fees.inrAmountOrNull() },
            quantityOf = { (it as Sell).quantity },
        )

        pairs.forEachIndexed { pairIdx, (buyEv, sellEv, units) ->
            val (_, buyAmount, buyFees) = buyAlloc.getValue(pairIdx)
            val (_, sellAmount, sellFees) = sellAlloc.getValue(pairIdx)
            matches += SpeculativeMatch(
                buyEventId = buyEv.id,
                sellEventId = sellEv.id,
                accountId = accountId,
                instrumentId = instrumentId,
                // Chavanni owner_pan (engine.py match_same_day_trades):
                // the account owner, else the buy's attributed
                // person, else the sell's, else unattributed —
                // never silently the buy event's person when the
                // account belongs to someone else.
                personId = context.accountOwnerByAccountId[accountId]
                    ?: buyEv.meta.personId ?: sellEv.meta.personId,
                tradeDate = day,
                quantity = units.norm(),
                buyAmount = buyAmount,
                buyFees = buyFees,
                sellAmount = sellAmount,
                sellFees = sellFees,
            )
        }
    }

    if (remainders.isEmpty()) return effective to matches
    val netted = effective.mapNotNull { event ->
        val remainder = remainders[event.id] ?: return@mapNotNull event
        if (remainder.units.signum() <= 0) return@mapNotNull null
        when (event) {
            is Buy -> event.copy(
                quantity = remainder.units.norm(),
                pricePerUnit = null,
                totalCost = remainder.amount?.takeIf { it.signum() >= 0 }?.let { Money(it) },
                fees = remainder.fees?.takeIf { it.signum() >= 0 }?.let { Money(it) },
            )
            is Sell -> event.copy(
                quantity = remainder.units.norm(),
                pricePerUnit = null,
                totalProceeds = remainder.amount?.takeIf { it.signum() >= 0 }?.let { Money(it) },
                fees = remainder.fees?.takeIf { it.signum() >= 0 }?.let { Money(it) },
            )
            else -> event
        }
    }
    return netted to matches
}
