package com.homefolio.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class EventSource {
    MANUAL, CAS_IMPORT, BROKER_IMPORT, BANK_IMPORT, FEED, OPENING_BALANCE, SYSTEM
}

/**
 * Metadata common to every ledger event.
 *
 * @param businessDate IST trade/effective date; `null` = unknown date (never epoch).
 * @param recordedAt when the event entered the ledger (ordering tie-break only).
 * @param dedupKey stable source identity for idempotent re-import, e.g. a hash of
 *   (source, folio, date, type, quantity, amount). Null = not dedupable (manual).
 * @param occurrenceIndex distinguishes genuinely identical transactions sharing a
 *   [dedupKey] (e.g. two identical SIP instalments on one day): 0, 1, 2, …
 *   Identity for dedup is the pair (dedupKey, occurrenceIndex).
 */
data class EventMeta(
    val id: UUID = UUID.randomUUID(),
    val accountId: UUID,
    val instrumentId: UUID,
    val personId: UUID? = null,
    val businessDate: LocalDate? = null,
    val recordedAt: Instant = Instant.now(),
    val dedupKey: String? = null,
    val occurrenceIndex: Int = 0,
    val source: EventSource = EventSource.MANUAL,
    val quality: DataQuality = DataQuality.COMPLETE,
) {
    init {
        require(occurrenceIndex >= 0) { "occurrenceIndex must be >= 0" }
        require(dedupKey == null || dedupKey.isNotBlank()) { "dedupKey must not be blank" }
    }

    /** Dedup identity, or null when this event is not dedupable. */
    val dedupIdentity: String? get() = dedupKey?.let { "$it#$occurrenceIndex" }
}

/**
 * Append-only ledger events. Events are immutable facts; corrections happen by
 * appending a [Reversal] (and, if needed, a fresh corrected event), never by
 * editing or deleting. Unknown cost/date is `null`, never zero.
 *
 * Quantities and unit prices are [BigDecimal]; money totals are [Money].
 */
sealed interface LedgerEvent {
    val meta: EventMeta
    val id: UUID get() = meta.id
}

private fun requirePositiveQuantity(q: BigDecimal) =
    require(q.signum() > 0) { "quantity must be > 0, was $q" }

private fun requireNonNegative(value: BigDecimal?, name: String) =
    require(value == null || value.signum() >= 0) { "$name must be >= 0, was $value" }

private fun requireNonNegativeMoney(value: Money?, name: String) =
    requireNonNegative(value?.amount, name)

/** Purchase / SIP instalment. Cost unknown iff both price and total are null. */
data class Buy(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val pricePerUnit: BigDecimal? = null,
    /** Total cost incl. charges when known from source; takes precedence over qty×price. */
    val totalCost: Money? = null,
    val fees: Money? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
        requireNonNegative(pricePerUnit, "pricePerUnit")
        requireNonNegativeMoney(totalCost, "totalCost")
        requireNonNegativeMoney(fees, "fees")
    }

    /** Total cost incl. fees, or null when unknown (never zero-filled). */
    val resolvedTotalCost: Money?
        get() = totalCost
            ?: pricePerUnit?.let { Money(it * quantity + (fees?.amount ?: BigDecimal.ZERO)) }

    /** Unit cost incl. fees, or null when unknown. Scale 8 for MF NAV precision. */
    val unitCost: BigDecimal?
        get() = resolvedTotalCost?.amount?.divide(quantity, 8, RoundingMode.HALF_UP)
}

/**
 * IDCW/dividend reinvestment (Chavanni `DIVIDEND_REINVEST`): the dividend
 * never left the holding, it bought more units. Lot semantics are exactly
 * [Buy]'s (quantity at reinvest cost, FIFO from the reinvest date), but it
 * is NOT an external cash flow — Chavanni keeps it in neither
 * `INFLOW_TYPES` nor `OUTFLOW_TYPES` (analytics/returns.py:78-104), so
 * XIRR/TWR/monthly cashflows emit no flow for it and the instrument is
 * never left out of a return because of it. The reinvested amount IS
 * dividend income (analytics/income.py:52 `INCOME_EVENT_TYPES`).
 *
 * [totalCost] is the lot cost incl. charges when known (oracle
 * amount + fees); [dividendAmount] recovers the gross dividend
 * (oracle amount) by removing separately-stated [fees].
 * Cost unknown iff both price and total are null.
 */
data class DividendReinvest(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val pricePerUnit: BigDecimal? = null,
    /** Total lot cost incl. charges when known; takes precedence over qty×price. */
    val totalCost: Money? = null,
    val fees: Money? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
        requireNonNegative(pricePerUnit, "pricePerUnit")
        requireNonNegativeMoney(totalCost, "totalCost")
        requireNonNegativeMoney(fees, "fees")
    }

    /** Total lot cost incl. fees, or null when unknown (never zero-filled). */
    val resolvedTotalCost: Money?
        get() = totalCost
            ?: pricePerUnit?.let { Money(it * quantity + (fees?.amount ?: BigDecimal.ZERO)) }

    /** Unit cost incl. fees, or null when unknown. Scale 8 for MF NAV precision. */
    val unitCost: BigDecimal?
        get() = resolvedTotalCost?.amount?.divide(quantity, 8, RoundingMode.HALF_UP)

    /**
     * Gross dividend reinvested (income), or null when the cost is
     * unknown. Separately-stated charges are not income; when charges
     * were never separated they stay inside, as the source printed one
     * combined amount.
     */
    val dividendAmount: Money?
        get() = resolvedTotalCost?.let { cost ->
            val feeAmount = fees?.takeIf { it.currency == cost.currency }?.amount
                ?: BigDecimal.ZERO
            Money(cost.amount - feeAmount, cost.currency)
        }
}

/** Sale / redemption. Proceeds unknown iff both price and total are null. */
data class Sell(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val pricePerUnit: BigDecimal? = null,
    /** Net proceeds after charges when known from source; takes precedence. */
    val totalProceeds: Money? = null,
    val fees: Money? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
        requireNonNegative(pricePerUnit, "pricePerUnit")
        requireNonNegativeMoney(totalProceeds, "totalProceeds")
        requireNonNegativeMoney(fees, "fees")
    }

    val resolvedProceeds: Money?
        get() = totalProceeds
            ?: pricePerUnit?.let { Money(it * quantity - (fees?.amount ?: BigDecimal.ZERO)) }
}

data class Dividend(
    override val meta: EventMeta,
    val amount: Money,
    val quantityHeld: BigDecimal? = null,
) : LedgerEvent {
    init {
        require(amount.amount.signum() >= 0) { "dividend amount must be >= 0" }
        requireNonNegative(quantityHeld, "quantityHeld")
    }
}

data class Interest(
    override val meta: EventMeta,
    val amount: Money,
) : LedgerEvent {
    init {
        require(amount.amount.signum() >= 0) { "interest amount must be >= 0" }
    }
}

/** Stock split: each [ratioDenominator] shares become [ratioNumerator] (2:1 split = 2/1). */
data class Split(
    override val meta: EventMeta,
    val ratioNumerator: Int,
    val ratioDenominator: Int,
) : LedgerEvent {
    init {
        require(ratioNumerator > 0 && ratioDenominator > 0) { "split ratio must be positive" }
        require(ratioNumerator != ratioDenominator) { "split ratio must not be 1:1" }
    }

    val factor: BigDecimal
        get() = BigDecimal(ratioNumerator).divide(BigDecimal(ratioDenominator), 12, RoundingMode.HALF_UP)
}

/** Bonus issue: [ratioNumerator] free shares per [ratioDenominator] held (1:1 bonus = 1/1). */
data class Bonus(
    override val meta: EventMeta,
    val ratioNumerator: Int,
    val ratioDenominator: Int,
) : LedgerEvent {
    init {
        require(ratioNumerator > 0 && ratioDenominator > 0) { "bonus ratio must be positive" }
    }

    /** Quantity multiplier, e.g. 1:1 bonus -> 2, 1:2 bonus -> 1.5. */
    val factor: BigDecimal
        get() = BigDecimal.ONE + BigDecimal(ratioNumerator)
            .divide(BigDecimal(ratioDenominator), 12, RoundingMode.HALF_UP)
}

/**
 * Pre-existing holding brought into the ledger (e.g. from a CAS holdings snapshot
 * with no transaction history). [acquiredDate]/cost are null when unknown.
 */
data class OpeningLot(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val costPerUnit: BigDecimal? = null,
    val totalCost: Money? = null,
    val acquiredDate: LocalDate? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
        requireNonNegative(costPerUnit, "costPerUnit")
        requireNonNegativeMoney(totalCost, "totalCost")
    }

    val resolvedTotalCost: Money?
        get() = totalCost ?: costPerUnit?.let { Money(it * quantity) }

    val unitCost: BigDecimal?
        get() = costPerUnit ?: totalCost?.amount?.divide(quantity, 8, RoundingMode.HALF_UP)
}

/** Negates a previous event. The original stays in the ledger (append-only). */
data class Reversal(
    override val meta: EventMeta,
    val reversesEventId: UUID,
    val reason: String? = null,
) : LedgerEvent {
    init {
        require(reversesEventId != meta.id) { "an event cannot reverse itself" }
    }
}

/** Units arriving without a purchase (gift, demat transfer, transmission). */
data class TransferIn(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val costPerUnit: BigDecimal? = null,
    val totalCost: Money? = null,
    /** Original acquisition date if known (holding period carries over). */
    val acquiredDate: LocalDate? = null,
    val fromAccountId: UUID? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
        requireNonNegative(costPerUnit, "costPerUnit")
        requireNonNegativeMoney(totalCost, "totalCost")
    }

    val resolvedTotalCost: Money?
        get() = totalCost ?: costPerUnit?.let { Money(it * quantity) }

    val unitCost: BigDecimal?
        get() = costPerUnit ?: totalCost?.amount?.divide(quantity, 8, RoundingMode.HALF_UP)
}

/** Units leaving without a sale. Consumes FIFO lots; not a realised gain. */
data class TransferOut(
    override val meta: EventMeta,
    val quantity: BigDecimal,
    val toAccountId: UUID? = null,
) : LedgerEvent {
    init {
        requirePositiveQuantity(quantity)
    }
}

/** Standalone charge (AMC, DP charge, exit load booked separately, …). */
data class Fee(
    override val meta: EventMeta,
    val amount: Money,
    val description: String? = null,
) : LedgerEvent {
    init {
        require(amount.amount.signum() >= 0) { "fee amount must be >= 0" }
    }
}
