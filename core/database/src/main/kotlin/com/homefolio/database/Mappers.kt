package com.homefolio.database

import com.homefolio.model.Account
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventMeta
import com.homefolio.model.Fee
import com.homefolio.model.Instrument
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.Person
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.Instant

/**
 * Entity <-> core:model domain mapping. This is the only place Room types
 * meet domain types; Room entities never leak into features or core logic
 * (architecture §2 rule 4), and core:model never sees Room.
 *
 * Reading a ledger row revalidates through the domain constructors
 * (positive quantities, masked PAN, ratio rules, ...), so a corrupt or
 * hand-edited row fails loudly at the repository boundary instead of
 * projecting silently wrong money figures. Unknown cost/date stays null
 * in both directions — never 0, never epoch.
 */

// --- Person / Account / Instrument ------------------------------------------
// createdAt/updatedAt/archivedAt are persistence metadata with no domain
// counterpart. On update, the repository must pass the existing row's
// createdAt (and archivedAt) back in; the defaults are for first insert.

fun Person.toEntity(
    createdAt: Instant = Instant.now(),
    updatedAt: Instant = createdAt,
    archivedAt: Instant? = null,
): PersonEntity = PersonEntity(
    id = id,
    displayName = displayName,
    panMasked = panMasked,
    relationship = relationship,
    createdAt = createdAt,
    updatedAt = updatedAt,
    archivedAt = archivedAt,
)

fun PersonEntity.toDomain(): Person = Person(
    id = id,
    displayName = displayName,
    panMasked = panMasked,
    relationship = relationship,
)

fun Account.toEntity(
    createdAt: Instant = Instant.now(),
    updatedAt: Instant = createdAt,
    archivedAt: Instant? = null,
): AccountEntity = AccountEntity(
    id = id,
    personId = personId,
    type = type,
    label = label,
    institution = institution,
    identifierMasked = identifierMasked,
    createdAt = createdAt,
    updatedAt = updatedAt,
    archivedAt = archivedAt,
)

fun AccountEntity.toDomain(): Account = Account(
    id = id,
    personId = personId,
    type = type,
    label = label,
    institution = institution,
    identifierMasked = identifierMasked,
)

fun Instrument.toEntity(
    createdAt: Instant = Instant.now(),
    updatedAt: Instant = createdAt,
): InstrumentEntity = InstrumentEntity(
    id = id,
    assetClass = assetClass,
    name = name,
    isin = isin,
    schemeCode = schemeCode,
    symbol = symbol,
    currency = currency,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun InstrumentEntity.toDomain(): Instrument = Instrument(
    id = id,
    assetClass = assetClass,
    name = name,
    isin = isin,
    schemeCode = schemeCode,
    symbol = symbol,
    currency = currency,
)

// --- Ledger events ------------------------------------------------------------

/**
 * @param importId batch that created this event, when committed via an
 *   import; null for manual/system events. Provenance only — the domain
 *   event itself does not carry it.
 */
fun LedgerEvent.toEntity(importId: java.util.UUID? = null): LedgerEventEntity {
    val meta = meta
    val base = LedgerEventEntity(
        id = meta.id,
        type = typeOf(this),
        accountId = meta.accountId,
        instrumentId = meta.instrumentId,
        personId = meta.personId,
        businessDate = meta.businessDate,
        recordedAt = meta.recordedAt,
        dedupKey = meta.dedupKey,
        occurrenceIndex = meta.occurrenceIndex,
        source = meta.source,
        qualityState = meta.quality.state,
        qualityReasons = meta.quality.reasons,
        importId = importId,
        // Set on the base row so entity init validation (REVERSAL <=>
        // reversal_of present) holds before the per-type copy below.
        reversalOf = (this as? Reversal)?.reversesEventId,
        reversalReason = (this as? Reversal)?.reason,
        currency = currencyOf(this),
    )
    return when (this) {
        is Buy -> base.copy(
            quantity = quantity,
            pricePerUnit = pricePerUnit,
            totalCost = totalCost?.amount,
            fees = fees?.amount,
        )
        is Sell -> base.copy(
            quantity = quantity,
            pricePerUnit = pricePerUnit,
            totalProceeds = totalProceeds?.amount,
            fees = fees?.amount,
        )
        is DividendReinvest -> base.copy(
            quantity = quantity,
            pricePerUnit = pricePerUnit,
            totalCost = totalCost?.amount,
            fees = fees?.amount,
        )
        is Dividend -> base.copy(amount = amount.amount, quantityHeld = quantityHeld)
        is Interest -> base.copy(amount = amount.amount)
        is Split -> base.copy(ratioNumerator = ratioNumerator, ratioDenominator = ratioDenominator)
        is Bonus -> base.copy(ratioNumerator = ratioNumerator, ratioDenominator = ratioDenominator)
        is OpeningLot -> base.copy(
            quantity = quantity,
            costPerUnit = costPerUnit,
            totalCost = totalCost?.amount,
            acquiredDate = acquiredDate,
        )
        is Reversal -> base.copy(reversalOf = reversesEventId, reversalReason = reason)
        is TransferIn -> base.copy(
            quantity = quantity,
            costPerUnit = costPerUnit,
            totalCost = totalCost?.amount,
            acquiredDate = acquiredDate,
            fromAccountId = fromAccountId,
        )
        is TransferOut -> base.copy(quantity = quantity, toAccountId = toAccountId)
        is Fee -> base.copy(amount = amount.amount, description = description)
    }
}

fun LedgerEventEntity.toDomain(): LedgerEvent {
    val meta = EventMeta(
        id = id,
        accountId = accountId,
        instrumentId = instrumentId,
        personId = personId,
        businessDate = businessDate,
        recordedAt = recordedAt,
        dedupKey = dedupKey,
        occurrenceIndex = occurrenceIndex,
        source = source,
        quality = DataQuality(qualityState, qualityReasons),
    )
    fun required(value: BigDecimal?, column: String): BigDecimal =
        requireNotNull(value) { "ledger event $id ($type) is missing required column $column" }
    fun requiredInt(value: Int?, column: String): Int =
        requireNotNull(value) { "ledger event $id ($type) is missing required column $column" }
    fun money(value: BigDecimal?): Money? = value?.let { Money(it, currency) }

    return when (type) {
        LedgerEventType.BUY -> Buy(
            meta = meta,
            quantity = required(quantity, "quantity"),
            pricePerUnit = pricePerUnit,
            totalCost = money(totalCost),
            fees = money(fees),
        )
        LedgerEventType.SELL -> Sell(
            meta = meta,
            quantity = required(quantity, "quantity"),
            pricePerUnit = pricePerUnit,
            totalProceeds = money(totalProceeds),
            fees = money(fees),
        )
        LedgerEventType.DIVIDEND_REINVEST -> DividendReinvest(
            meta = meta,
            quantity = required(quantity, "quantity"),
            pricePerUnit = pricePerUnit,
            totalCost = money(totalCost),
            fees = money(fees),
        )
        LedgerEventType.DIVIDEND -> Dividend(
            meta = meta,
            amount = Money(required(amount, "amount"), currency),
            quantityHeld = quantityHeld,
        )
        LedgerEventType.INTEREST -> Interest(
            meta = meta,
            amount = Money(required(amount, "amount"), currency),
        )
        LedgerEventType.SPLIT -> Split(
            meta = meta,
            ratioNumerator = requiredInt(ratioNumerator, "ratio_numerator"),
            ratioDenominator = requiredInt(ratioDenominator, "ratio_denominator"),
        )
        LedgerEventType.BONUS -> Bonus(
            meta = meta,
            ratioNumerator = requiredInt(ratioNumerator, "ratio_numerator"),
            ratioDenominator = requiredInt(ratioDenominator, "ratio_denominator"),
        )
        LedgerEventType.OPENING_LOT -> OpeningLot(
            meta = meta,
            quantity = required(quantity, "quantity"),
            costPerUnit = costPerUnit,
            totalCost = money(totalCost),
            acquiredDate = acquiredDate,
        )
        LedgerEventType.REVERSAL -> Reversal(
            meta = meta,
            reversesEventId = requireNotNull(reversalOf) {
                "ledger event $id (REVERSAL) is missing required column reversal_of"
            },
            reason = reversalReason,
        )
        LedgerEventType.TRANSFER_IN -> TransferIn(
            meta = meta,
            quantity = required(quantity, "quantity"),
            costPerUnit = costPerUnit,
            totalCost = money(totalCost),
            acquiredDate = acquiredDate,
            fromAccountId = fromAccountId,
        )
        LedgerEventType.TRANSFER_OUT -> TransferOut(
            meta = meta,
            quantity = required(quantity, "quantity"),
            toAccountId = toAccountId,
        )
        LedgerEventType.FEE -> Fee(
            meta = meta,
            amount = Money(required(amount, "amount"), currency),
            description = description,
        )
    }
}

private fun typeOf(event: LedgerEvent): LedgerEventType = when (event) {
    is Buy -> LedgerEventType.BUY
    is Sell -> LedgerEventType.SELL
    is DividendReinvest -> LedgerEventType.DIVIDEND_REINVEST
    is Dividend -> LedgerEventType.DIVIDEND
    is Interest -> LedgerEventType.INTEREST
    is Split -> LedgerEventType.SPLIT
    is Bonus -> LedgerEventType.BONUS
    is OpeningLot -> LedgerEventType.OPENING_LOT
    is Reversal -> LedgerEventType.REVERSAL
    is TransferIn -> LedgerEventType.TRANSFER_IN
    is TransferOut -> LedgerEventType.TRANSFER_OUT
    is Fee -> LedgerEventType.FEE
}

/**
 * The row stores one currency for all its money columns (INR in V1).
 * A domain event mixing currencies is a programming error; reject it
 * here rather than silently re-denominating an amount.
 */
private fun currencyOf(event: LedgerEvent): String {
    val currencies = when (event) {
        is Buy -> listOfNotNull(event.totalCost, event.fees)
        is Sell -> listOfNotNull(event.totalProceeds, event.fees)
        is DividendReinvest -> listOfNotNull(event.totalCost, event.fees)
        is Dividend -> listOf(event.amount)
        is Interest -> listOf(event.amount)
        is OpeningLot -> listOfNotNull(event.totalCost)
        is TransferIn -> listOfNotNull(event.totalCost)
        is Fee -> listOf(event.amount)
        is Split, is Bonus, is Reversal, is TransferOut -> emptyList()
    }.map { it.currency }.distinct()
    require(currencies.size <= 1) { "ledger event ${event.id} mixes currencies: $currencies" }
    return currencies.firstOrNull() ?: Money.INR
}
