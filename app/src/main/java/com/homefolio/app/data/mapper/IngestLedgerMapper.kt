package com.homefolio.app.data.mapper

import com.homefolio.ingest.ParsedHolding
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.SourceKind
import com.homefolio.ingest.TxType
import com.homefolio.ingest.canonicalAmcKey
import com.homefolio.model.Bonus
import com.homefolio.model.Buy
import com.homefolio.model.DataQuality
import com.homefolio.model.Dividend
import com.homefolio.model.DividendReinvest
import com.homefolio.model.EventMeta
import com.homefolio.model.EventSource
import com.homefolio.model.Fee
import com.homefolio.model.Interest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.Money
import com.homefolio.model.OpeningLot
import com.homefolio.model.QualityReason
import com.homefolio.model.Sell
import com.homefolio.model.Split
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
 *    missing dividend amount, unmapped type, non-INR currency) is
 *    [MappingResult.NeedsReview], never a fabricated event.
 *  - MF CAS bonus credits (mfRawType=BONUS, cas_pdf.py TXN_MAP
 *    BONUS->BUY) map to a nil-cost [Buy] of the credited quantity,
 *    never a ratio [Bonus] needing review; segregation credits
 *    (SEGREGATION) map to [TransferIn] with acquired/cost quality
 *    flags from the statement (cas_pdf.py:1116-1144).
 *  - Bonus/split rows are applied as [Bonus]/[Split] ledger events when
 *    the ratio is stated in the row wording ("Bonus 1:1", "2 for 1
 *    split", face value "Rs 10 to Rs 5") or, for a bonus credit, can be
 *    derived exactly from the credited quantity and
 *    [MappingContext.heldQuantityBefore]. A ratio-less row is not
 *    guessed: it goes to review, and the ratio can be entered from the
 *    holding's Add transaction flow instead. Rights rows always need
 *    review (subscription price/quantity are not a ratio).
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
    /** Set when identity is ambiguous (PAN-suffix collision / no PAN
     * with several people): row goes to review, never silently merged. */
    val reviewReason: String? = null,
    /**
     * Quantity held immediately before this row, when the caller knows it
     * from the ledger. Only used to derive a bonus ratio exactly from a
     * credited quantity (ratio = credited : held) when the statement
     * wording states no ratio. Null (the default) = not known; the ratio
     * is then never guessed.
     */
    val heldQuantityBefore: BigDecimal? = null,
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
        SourceKind.UPSTOX, SourceKind.KOTAK_NEO, SourceKind.GENERIC_CSV, SourceKind.XLSX,
        SourceKind.COLUMN_MAPPING, SourceKind.CHAVANNI_CSV,
        SourceKind.STATEMENT_V1,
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
        context.reviewReason?.let {
            return MappingResult.NeedsReview(transaction, listOf(it))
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

        fun meta(
            costKnown: Boolean,
            acquiredKnown: Boolean = true,
        ): EventMeta {
            var quality = DataQuality.of(
                cost = if (costKnown) BigDecimal.ONE else null,
                // Acquired date unknown (gift/transmission/
                // segregation/merger-in) is UNKNOWN_DATE quality
                // even though the statement date is known.
                date = if (acquiredKnown) transaction.tradeDate else null,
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

        // cas_pdf.py:56-73 TXN_MAP BONUS->BUY with bonus_credit
        // detail: a nil-cost lot of the credited quantity (stamp
        // duty allocated to it is its only cost). Never a ratio
        // CORPORATE_ACTION NeedsReview.
        if (transaction.rawFields["mfRawType"] == "BONUS" ||
            transaction.rawFields["bonusCredit"] == "true"
        ) {
            val qty = requireQuantity()
                ?: return needsQuantity(transaction, type)
            warnings += "Bonus units credited as a nil-cost lot"
            return MappingResult.Mapped(
                Buy(
                    meta = meta(costKnown = true),
                    quantity = qty,
                    pricePerUnit = BigDecimal.ZERO,
                    totalCost = Money(charges ?: BigDecimal.ZERO),
                    fees = charges?.let { Money(it) },
                ),
                warnings,
            )
        }
        // cas_pdf.py SEGREGATION: segregated units arrive with
        // acquired_known=false and cost_known=false when no amount
        // is printed (cost split by NAV is not done); a printed
        // amount is the cost carried over.
        if (transaction.rawFields["mfRawType"] == "SEGREGATION") {
            val qty = requireQuantity()
                ?: return needsQuantity(transaction, type)
            val costKnown = amount != null &&
                transaction.rawFields["costKnown"] != "false"
            warnings += "Segregated portfolio units; original " +
                "acquisition date carries over from the main fund"
            return MappingResult.Mapped(
                TransferIn(
                    meta = meta(
                        costKnown = costKnown,
                        acquiredKnown = false,
                    ),
                    quantity = qty,
                    costPerUnit = null,
                    totalCost = if (costKnown) {
                        amount?.let { Money(it) }
                    } else {
                        null
                    },
                    acquiredDate = null,
                ),
                warnings,
            )
        }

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

            TxType.DIVIDEND_REINVEST -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                // Same cost shape as a purchase (lot cost incl.
                // charges; gross dividend = cost less charges),
                // but the marker keeps it out of external cash
                // flows and in dividend income.
                val totalCost = when {
                    amount != null && charges != null -> Money(amount + charges)
                    amount != null -> Money(amount)
                    else -> null // resolved from qty x price (+fees) if price known
                }
                DividendReinvest(
                    meta = meta(costKnown = totalCost != null || price != null),
                    quantity = qty,
                    pricePerUnit = price,
                    totalCost = totalCost,
                    fees = charges?.let { Money(it) },
                )
            }

            TxType.SELL, TxType.REDEMPTION, TxType.SWITCH_OUT -> {
                val qty = requireQuantity() ?: return needsQuantity(transaction, type)
                if (amount != null && charges != null && charges > amount) {
                    return MappingResult.NeedsReview(
                        transaction,
                        listOf("Charges exceed sale amount; check the amount and charges"),
                    )
                }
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
                // cas_pdf.py detail flags: gift/transmission/
                // merger-in cost and acquisition belong to the
                // previous owner/scheme (costKnown/acquiredKnown
                // false) — the statement amount/NAV is not cost.
                val costKnown = transaction.rawFields["costKnown"] !=
                    "false" && (amount != null || price != null)
                val acquiredKnown =
                    transaction.rawFields["acquiredKnown"] != "false"
                TransferIn(
                    meta = meta(
                        costKnown = costKnown,
                        acquiredKnown = acquiredKnown,
                    ),
                    quantity = qty,
                    costPerUnit = if (costKnown) price else null,
                    totalCost = if (costKnown) {
                        amount?.let { Money(it) }
                    } else {
                        null
                    },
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

            TxType.CORPORATE_ACTION -> {
                val parsed = parseCorporateAction(transaction, context)
                    ?: return MappingResult.NeedsReview(
                        transaction,
                        listOf(corporateActionReviewReason(transaction)),
                    )
                warnings += "Applied as ${parsed.label} from the statement; " +
                    "total cost is unchanged, quantity is adjusted"
                if (amount != null) {
                    warnings += "Statement amount on this corporate-action " +
                        "row was not treated as cost or proceeds"
                }
                when (parsed.kind) {
                    CorporateActionKind.BONUS -> Bonus(
                        meta = meta(costKnown = true),
                        ratioNumerator = parsed.numerator,
                        ratioDenominator = parsed.denominator,
                    )
                    CorporateActionKind.SPLIT -> Split(
                        meta = meta(costKnown = true),
                        ratioNumerator = parsed.numerator,
                        ratioDenominator = parsed.denominator,
                    )
                }
            }
        }
        return MappingResult.Mapped(event, warnings)
    }

    // -------------------------------------------------- corporate actions

    private enum class CorporateActionKind { BONUS, SPLIT }

    private data class ParsedCorporateAction(
        val kind: CorporateActionKind,
        val numerator: Int,
        val denominator: Int,
    ) {
        val label: String
            get() = (if (kind == CorporateActionKind.BONUS) "bonus" else "split") +
                " $numerator:$denominator"
    }

    /** Wording that may carry the ratio: type, notes, descriptive fields. */
    private fun corporateActionText(transaction: ParsedTransaction): String {
        val descriptiveKeys = listOf(
            "ratio", "bonus", "split", "type", "description",
            "particular", "note", "action", "detail",
        )
        val fields = transaction.rawFields.entries
            .filter { (key, _) ->
                descriptiveKeys.any { key.lowercase().contains(it) }
            }
            .map { it.value }
        return (listOfNotNull(transaction.rawType, transaction.notes) + fields)
            .joinToString(" | ")
    }

    private fun corporateActionReviewReason(transaction: ParsedTransaction): String {
        val text = corporateActionText(transaction).lowercase()
        return when {
            "rights" in text ->
                "Rights issue needs its subscription quantity and price " +
                    "confirmed; it is not applied as a bonus or split"
            "bonus" in text || "split" in text || "sub" in text ->
                "Corporate action ratio is not stated in the statement; " +
                    "add the bonus/split ratio from the holding's " +
                    "Add transaction flow"
            else ->
                "Corporate action kind and ratio are not stated in the " +
                    "statement; add the bonus/split ratio from the " +
                    "holding's Add transaction flow"
        }
    }

    /**
     * Bonus/split with its ratio, from statement wording or (bonus only)
     * from credited quantity over quantity held before. Null = the ratio
     * would have to be invented, so the row goes to review instead.
     * Split quantity is never used this way: statements variously print
     * the incremental credit or the post-split total, so deriving a
     * split factor from it could double-count.
     */
    private fun parseCorporateAction(
        transaction: ParsedTransaction,
        context: MappingContext,
    ): ParsedCorporateAction? {
        val text = corporateActionText(transaction)
        val lower = text.lowercase()
        if ("rights" in lower) return null
        val kind = when {
            "bonus" in lower -> CorporateActionKind.BONUS
            "split" in lower || "sub-division" in lower ||
                "subdivision" in lower || "sub division" in lower ||
                "consolidation" in lower -> CorporateActionKind.SPLIT
            else -> return null
        }

        val stated = faceValueRatio(kind, lower)
            ?: colonRatio(lower)
            ?: forEveryRatio(lower)
        val ratio = stated ?: derivedBonusRatio(kind, transaction, context)
            ?: return null
        val (numerator, denominator) = ratio
        if (numerator !in 1..MAX_RATIO_PART || denominator !in 1..MAX_RATIO_PART) {
            return null
        }
        if (kind == CorporateActionKind.SPLIT && numerator == denominator) return null
        return ParsedCorporateAction(kind, numerator, denominator)
    }

    /** "face value Rs 10 to Rs 5" / "Rs.10/- to Rs.2/-": split 2:1 / 5:1. */
    private fun faceValueRatio(
        kind: CorporateActionKind,
        lower: String,
    ): Pair<Int, Int>? {
        if (kind != CorporateActionKind.SPLIT) return null
        val match = Regex(
            """(?:face\s*value|fv|rs\.?|₹)\s*(\d+(?:\.\d+)?)\s*(?:/-)?\s*""" +
                """(?:to|into|->|→)\s*(?:rs\.?|₹)?\s*(\d+(?:\.\d+)?)""",
        ).find(lower) ?: return null
        val oldValue = match.groupValues[1].toBigDecimalOrNull() ?: return null
        val newValue = match.groupValues[2].toBigDecimalOrNull() ?: return null
        if (oldValue.signum() <= 0 || newValue.signum() <= 0) return null
        // Split ratio = old face value : new face value, reduced.
        return reducedRatio(oldValue, newValue)
    }

    /**
     * "1:1", "bonus ratio 3 : 2", "split 2:1". The ratio must directly
     * follow the bonus/split/ratio wording or stand alone as a field
     * value, so an unrelated "10:30" time in a note is never read as
     * a ratio.
     */
    private fun colonRatio(lower: String): Pair<Int, Int>? {
        val nearKeyword = Regex(
            """(?:bonus|split|ratio|sub[- ]?division|consolidation)""" +
                """(?:\s+(?:ratio|issue|shares?|units?|of))*\s*[:\-]?\s*""" +
                """(\d{1,5})\s*:\s*(\d{1,5})\b""",
        ).find(lower)
        val standalone = lower.split('|').firstNotNullOfOrNull { segment ->
            Regex("""^(\d{1,5})\s*:\s*(\d{1,5})$""").find(segment.trim())
        }
        val match = nearKeyword ?: standalone ?: return null
        val numerator = match.groupValues[1].toIntOrNull() ?: return null
        val denominator = match.groupValues[2].toIntOrNull() ?: return null
        return reducedRatio(numerator, denominator)
    }

    /** "1 for 2", "2-for-1", "one share for every two held". */
    private fun forEveryRatio(lower: String): Pair<Int, Int>? {
        val words = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        )
        val token = """(\d{1,5}|one|two|three|four|five)"""
        val match = Regex(
            """\b$token\s*(?:shares?|units?)?\s*(?:-|for|per)\s*""" +
                """(?:every\s*)?$token\b""",
        ).find(lower) ?: return null
        fun part(raw: String): Int? = raw.toIntOrNull() ?: words[raw]
        val numerator = part(match.groupValues[1]) ?: return null
        val denominator = part(match.groupValues[2]) ?: return null
        return reducedRatio(numerator, denominator)
    }

    /**
     * Bonus credit with no stated ratio: ratio = credited : held-before,
     * reduced exactly. Needs both quantities; fractional units are scaled
     * to integers so the factor is exact, never rounded to a neat ratio.
     */
    private fun derivedBonusRatio(
        kind: CorporateActionKind,
        transaction: ParsedTransaction,
        context: MappingContext,
    ): Pair<Int, Int>? {
        if (kind != CorporateActionKind.BONUS) return null
        val credited = transaction.quantity?.takeIf { it.signum() > 0 } ?: return null
        val held = context.heldQuantityBefore?.takeIf { it.signum() > 0 } ?: return null
        return reducedRatio(credited, held)
    }

    private fun reducedRatio(numerator: Int, denominator: Int): Pair<Int, Int>? {
        if (numerator <= 0 || denominator <= 0) return null
        val divisor = gcd(numerator, denominator)
        return (numerator / divisor) to (denominator / divisor)
    }

    private fun reducedRatio(
        numerator: BigDecimal,
        denominator: BigDecimal,
    ): Pair<Int, Int>? {
        val scale = maxOf(numerator.scale(), denominator.scale(), 0)
        if (scale > 8) return null
        val num = runCatching {
            numerator.movePointRight(scale).toBigIntegerExact()
        }.getOrNull() ?: return null
        val den = runCatching {
            denominator.movePointRight(scale).toBigIntegerExact()
        }.getOrNull() ?: return null
        if (num.signum() <= 0 || den.signum() <= 0) return null
        val divisor = num.gcd(den)
        val reducedNum = num / divisor
        val reducedDen = den / divisor
        if (reducedNum > MAX_RATIO_PART.toBigInteger() ||
            reducedDen > MAX_RATIO_PART.toBigInteger()
        ) {
            return null
        }
        return reducedNum.toInt() to reducedDen.toInt()
    }

    private fun gcd(a: Int, b: Int): Int =
        if (b == 0) a else gcd(b, a % b)

    private const val MAX_RATIO_PART: Int = 10_000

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
        // Snapshot-reconcile holdings are non-committable as
        // printed: the repository consumes them into an
        // unexplained-remainder opening lot first. Mapping one
        // directly would import the full opening balance on
        // top of the transactions that already explain it.
        if (holding.rawFields["snapshotReconcile"] == "true" ||
            holding.rawFields["holdingKind"] == "snapshot-reconcile" ||
            holding.rawFields["committable"] == "false"
        ) {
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
                    "Snapshot-reconcile opening balance is not " +
                        "committable directly; only the unexplained " +
                        "remainder becomes an opening lot",
                ),
            )
        }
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
        val costKnown = holding.rawFields["costKnown"] != "false" &&
            averageCost != null
        val quality = DataQuality.of(
            cost = if (costKnown) averageCost else null,
            date = null,
        )
        // Dedup identity includes account/folio identity and
        // amounts: the same scheme/quantity/date in another AMC,
        // folio or holder, or at a different cost/value, is a
        // different holding — identity+date+quantity alone lost
        // all but the first.
        fun norm(value: BigDecimal?): String =
            value?.stripTrailingZeros()?.toPlainString().orEmpty()
        val dedupKey = listOf(
            "holding", holding.source.name, identity,
            context.accountId.toString(),
            canonicalAmcKey(holding.rawFields["amc"]),
            holding.rawFields["mfIdentityHash"].orEmpty(),
            holding.instrument.folioMasked.orEmpty(),
            holding.rawFields["holderIdentityHash"].orEmpty(),
            holding.rawFields["holdingKind"].orEmpty(),
            holding.asOfDate?.toString() ?: "undated",
            norm(quantity), norm(averageCost),
            norm(holding.currentValue), norm(holding.price),
        ).joinToString(":")
        val event = OpeningLot(
            meta = EventMeta(
                id = eventId,
                accountId = context.accountId,
                instrumentId = context.instrumentId,
                personId = context.personId,
                businessDate = holding.asOfDate,
                recordedAt = recordedAt,
                dedupKey = dedupKey,
                occurrenceIndex = occurrenceIndex,
                source = eventSourceFor(holding.source),
                quality = quality,
            ),
            quantity = quantity,
            // costKnown=false: average cost is not a real cost.
            costPerUnit = if (costKnown) averageCost else null,
            totalCost = null,
            acquiredDate = null, // unknown; snapshot date is not acquisition
        )
        return MappingResult.Mapped(event, holding.warnings)
    }
}
