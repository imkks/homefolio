package com.homefolio.app.data.mapper

import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * core:ingest -> core:model ledger events.
 *
 * Invariants:
 *  - Unknown cost/date stays `null` (never 0, never epoch). A source amount
 *    or price of exactly 0 is treated as "not stated", not as free units.
 *  - The ingest fingerprint is preserved verbatim in
 *    [EventMeta.dedupKey] (`ingest:<sha256>`), so re-importing the same
 *    file is an idempotent no-op in AppendOnlyLedger. Genuinely identical
 *    rows in one batch are distinguished by [EventMeta.occurrenceIndex]
 *    (see [mapBatch]).
 *  - Anything that would require inventing a number (missing quantity,
 *    missing dividend amount, unmapped type, corporate action without a
 *    ratio, non-INR currency) is [MappingResult.NeedsReview], never a
 *    fabricated event.
 *
 * Identity resolution (which account/instrument/person a parsed row belongs
 * to) is the caller's job: parsers only carry masked refs, and matching
 * them to stored accounts/instruments needs the database. Pass the resolved
 * ids in [MappingContext]; a null context from the resolver means the row
 * could not be matched and must go to review.
 */
data class MappingContext(
    val accountId: UUID,
    val instrumentId: UUID,
    val personId: UUID? = null,
)

fun interface ImportIdentityResolver {
    /** Null = unmatched; the row is routed to review, not dropped. */
    fun resolve(transaction: ParsedTransaction): MappingContext?
}

sealed interface MappingResult {
    data class Mapped(
        val event: LedgerEvent,
        val warnings: List<String> = emptyList(),
    ) : MappingResult

    data class NeedsReview(
        val transaction: ParsedTransaction,
        val reasons: List<String>,
    ) : MappingResult
}

object IngestLedgerMapper {

    /** Dedup key stored on the ledger event; stable across re-imports. */
    fun dedupKeyFor(transaction: ParsedTransaction): String =
        "ingest:" + transaction.fingerprint()

    fun eventSourceFor(source: SourceKind): EventSource = when (source) {
        SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS, SourceKind.MFCENTRAL_CAS,
        SourceKind.NSDL_CAS, SourceKind.CDSL_CAS -> EventSource.CAS_IMPORT
        SourceKind.ZERODHA_TRADEBOOK, SourceKind.GROWW, SourceKind.KUVERA,
        SourceKind.UPSTOX, SourceKind.GENERIC_CSV, SourceKind.XLSX,
        SourceKind.UNKNOWN -> EventSource.BROKER_IMPORT
    }

    /**
     * Map one row. [occurrenceIndex] distinguishes identical rows sharing a
     * fingerprint within one batch (0 for the first); [mapBatch] assigns it.
     */
    fun map(
        transaction: ParsedTransaction,
        context: MappingContext?,
        occurrenceIndex: Int = 0,
        recordedAt: Instant = Instant.now(),
        eventId: UUID = UUID.randomUUID(),
    ): MappingResult {
        if (context == null) {
            return MappingResult.NeedsReview(
                transaction,
                listOf("Could not match this row to an account/instrument"),
            )
        }
        val currency = transaction.currency?.uppercase()
        if (currency != null && currency != Money.INR) {
            return MappingResult.NeedsReview(
                transaction,
                listOf("Non-INR currency '$currency' needs manual conversion"),
            )
        }
        val type = transaction.type ?: return MappingResult.NeedsReview(
            transaction,
            listOf("Unrecognised transaction type '${transaction.rawType ?: "unknown"}'"),
        )
        if (type == TxType.CORPORATE_ACTION) {
            // Split/bonus ratio is not in ParsedTransaction; inventing one
            // would corrupt quantities. Review must supply the ratio.
            return MappingResult.NeedsReview(
                transaction,
                listOf("Corporate action needs its split/bonus ratio confirmed"),
            )
        }
        val negatives = listOfNotNull(
            transaction.quantity?.takeIf { it.signum() < 0 }?.let { "quantity" },
            transaction.price?.takeIf { it.signum() < 0 }?.let { "price" },
            transaction.amount?.takeIf { it.signum() < 0 }?.let { "amount" },
            transaction.charges?.takeIf { it.signum() < 0 }?.let { "charges" },
        )
        if (negatives.isNotEmpty()) {
            return MappingResult.NeedsReview(
                transaction,
                listOf("Negative ${negatives.joinToString()} in source row"),
            )
        }

        val warnings = transaction.warnings.toMutableList()
        // Zero price/amount from a statement means "not stated" far more
        // often than "free"; keep unknown as null.
        val price = transaction.price?.takeIf { it.signum() > 0 }
        if (transaction.price != null && price == null) {
            warnings += "Source price was 0; treated as unknown"
        }
        val amount = transaction.amount?.takeIf { it.signum() > 0 }
        if (transaction.amount != null && amount == null) {
            warnings += "Source amount was 0; treated as unknown"
        }
        val charges = transaction.charges
        val quantity = transaction.quantity

        fun meta(costKnown: Boolean): EventMeta {
            var quality = DataQuality.of(
                cost = if (costKnown) BigDecimal.ONE else null,
                date = transaction.tradeDate,
            )
            if (transaction.confidence < 0.8) {
                quality = quality.with(QualityReason.UNRECONCILED)
                warnings += "Low parser confidence (${transaction.confidence})"
            }
            return EventMeta(
                id = eventId,
                accountId = context.accountId,
                instrumentId = context.instrumentId,
                personId = context.personId,
                businessDate = transaction.tradeDate, // null stays null
                recordedAt = recordedAt,
                dedupKey = dedupKeyFor(transaction),
                occurrenceIndex = occurrenceIndex,
                source = eventSourceFor(transaction.source),
                quality = quality,
            )
        }

        fun requireQuantity(): BigDecimal? =
            quantity?.takeIf { it.signum() > 0 }

        val event: LedgerEvent = when (type) {
            TxType.BUY, TxType.PURCHASE, TxType.SWITCH_IN -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                // Ingest amount is gross consideration; ledger totalCost
                // includes charges. Only combine when both are known.
                val totalCost = when {
                    amount != null && charges != null -> Money(amount + charges)
                    amount != null -> Money(amount)
                    else -> null // resolved from qty x price (+fees) if price known
                }
                Buy(
                    meta = meta(costKnown = totalCost != null || price != null),
                    quantity = qty,
                    pricePerUnit = price,
                    totalCost = totalCost,
                    fees = charges?.let { Money(it) },
                )
            }

            TxType.SELL, TxType.REDEMPTION, TxType.SWITCH_OUT -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                // Ledger totalProceeds is net of charges.
                val totalProceeds = when {
                    amount != null && charges != null -> Money(amount - charges)
                    amount != null -> Money(amount)
                    else -> null
                }
                Sell(
                    meta = meta(costKnown = totalProceeds != null || price != null),
                    quantity = qty,
                    pricePerUnit = price,
                    totalProceeds = totalProceeds,
                    fees = charges?.let { Money(it) },
                )
            }

            TxType.TRANSFER_IN -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                TransferIn(
                    meta = meta(costKnown = amount != null || price != null),
                    quantity = qty,
                    costPerUnit = price,
                    totalCost = amount?.let { Money(it) },
                    // Original acquisition date is not in the parsed row;
                    // tradeDate is the transfer date, not acquisition.
                    acquiredDate = null,
                )
            }

            TxType.TRANSFER_OUT -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                TransferOut(meta = meta(costKnown = true), quantity = qty)
            }

            TxType.DIVIDEND -> {
                val amt = amount ?: return MappingResult.NeedsReview(
                    transaction, listOf("Dividend amount is unknown"),
                )
                Dividend(
                    meta = meta(costKnown = true),
                    amount = Money(amt),
                    quantityHeld = quantity,
                )
            }

            TxType.INTEREST -> {
                val amt = amount ?: return MappingResult.NeedsReview(
                    transaction, listOf("Interest amount is unknown"),
                )
                Interest(meta = meta(costKnown = true), amount = Money(amt))
            }

            TxType.CHARGE -> {
                val amt = amount ?: charges ?: return MappingResult.NeedsReview(
                    transaction, listOf("Charge amount is unknown"),
                )
                Fee(
                    meta = meta(costKnown = true),
                    amount = Money(amt),
                    description = transaction.notes ?: transaction.rawType,
                )
            }

            TxType.CORPORATE_ACTION -> error("handled above")
        }
        return MappingResult.Mapped(event, warnings)
    }

    private fun needsQuantity(
        transaction: ParsedTransaction,
        type: TxType,
    ): MappingResult.NeedsReview = MappingResult.NeedsReview(
        transaction,
        listOf("${type.name} quantity is unknown or zero"),
    )

    /**
     * Map a batch, assigning occurrence indexes so genuinely identical rows
     * (same fingerprint) each get a distinct dedup identity, while a
     * re-import of the same batch reproduces the same identities.
     */
    fun mapBatch(
        transactions: List<ParsedTransaction>,
        resolver: ImportIdentityResolver,
        recordedAt: Instant = Instant.now(),
    ): List<MappingResult> {
        val seen = mutableMapOf<String, Int>()
        return transactions.map { tx ->
            val key = dedupKeyFor(tx)
            val occurrence = seen[key] ?: 0
            seen[key] = occurrence + 1
            map(tx, resolver.resolve(tx), occurrence, recordedAt)
        }
    }

    /**
     * CAS/holdings snapshot row -> [OpeningLot]. Acquisition date is unknown
     * (the snapshot date is not the purchase date) and average cost may be
     * null; both stay null and mark the lot PARTIAL.
     */
    fun mapHolding(
        holding: ParsedHolding,
        context: MappingContext?,
        occurrenceIndex: Int = 0,
        recordedAt: Instant = Instant.now(),
        eventId: UUID = UUID.randomUUID(),
    ): MappingResult {
        // ParsedHolding has no transaction to attach to NeedsReview; callers
        // that need the row kept should check quantity/context beforehand.
        // We still return NeedsReview with a synthetic carrier only when the
        // row itself is unusable, preserving source identity in reasons.
        val quantity = holding.quantity?.takeIf { it.signum() > 0 }
        if (context == null || quantity == null) {
            return MappingResult.NeedsReview(
                transaction = ParsedTransaction(
                    source = holding.source,
                    sourceRow = holding.sourceRow,
                    instrument = holding.instrument,
                    quantity = holding.quantity,
                    accountMasked = holding.accountMasked,
                    panMasked = holding.panMasked,
                    warnings = holding.warnings,
                ),
                reasons = listOf(
                    if (context == null) {
                        "Could not match this holding to an account/instrument"
                    } else {
                        "Holding quantity is unknown or zero"
                    },
                ),
            )
        }
        val averageCost = holding.averageCost?.takeIf { it.signum() > 0 }
        val identity = holding.instrument.identityKey() ?: "unknown"
        val quality = DataQuality.of(cost = averageCost, date = null)
        val event = OpeningLot(
            meta = EventMeta(
                id = eventId,
                accountId = context.accountId,
                instrumentId = context.instrumentId,
                personId = context.personId,
                businessDate = holding.asOfDate,
                recordedAt = recordedAt,
                dedupKey = "holding:${holding.source.name}:$identity:" +
                    "${holding.asOfDate ?: "undated"}:$quantity",
                occurrenceIndex = occurrenceIndex,
                source = eventSourceFor(holding.source),
                quality = quality,
            ),
            quantity = quantity,
            costPerUnit = averageCost, // null = unknown cost, never 0
            totalCost = null,
            acquiredDate = null, // unknown; snapshot date is not acquisition
        )
        return MappingResult.Mapped(event, holding.warnings)
    }
}
