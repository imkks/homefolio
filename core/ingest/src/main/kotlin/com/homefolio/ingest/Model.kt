package com.homefolio.ingest

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate

/**
 * Core ingest model.
 *
 * Locked conventions for the whole module:
 *  - Money / quantity / price are [BigDecimal]; never Double.
 *  - Unknown is `null`. Never 0, never "", never a sentinel date.
 *  - A raw PAN is never stored. Only [ParsedTransaction.panMasked] /
 *    [ImportPreview.panMasked] (see [maskPan]) may leave a parser, and file
 *    names / warnings / raw fields are PAN-sanitised before they are stored.
 *  - Flow is preview -> review -> commit -> undo. Parsers only produce a
 *    preview; nothing here writes to a ledger/database.
 */

enum class SourceKind {
    ZERODHA_TRADEBOOK,
    GROWW,
    KUVERA,
    UPSTOX,
    KOTAK_NEO,
    GENERIC_CSV,
    CAMS_CAS,
    KFINTECH_CAS,
    MFCENTRAL_CAS,
    NSDL_CAS,
    CDSL_CAS,
    XLSX,
    COLUMN_MAPPING,
    CHAVANNI_CSV,
    STATEMENT_V1,
    UNKNOWN,
}

enum class TxType {
    BUY,
    SELL,
    PURCHASE,        // mutual-fund purchase incl. SIP instalment
    REDEMPTION,
    SWITCH_IN,
    SWITCH_OUT,
    TRANSFER_IN,
    TRANSFER_OUT,
    DIVIDEND,
    INTEREST,
    CHARGE,
    CORPORATE_ACTION,
    ;

    /** Opposite leg used to build an append-only reversal, or null if none. */
    fun reversed(): TxType? = when (this) {
        BUY -> SELL
        SELL -> BUY
        PURCHASE -> REDEMPTION
        REDEMPTION -> PURCHASE
        SWITCH_IN -> SWITCH_OUT
        SWITCH_OUT -> SWITCH_IN
        TRANSFER_IN -> TRANSFER_OUT
        TRANSFER_OUT -> TRANSFER_IN
        DIVIDEND, INTEREST, CHARGE, CORPORATE_ACTION -> null
    }
}

data class InstrumentRef(
    val isin: String? = null,
    val symbol: String? = null,
    val name: String? = null,
    /** Mutual-fund folio, already masked by the parser (see [maskAccountRef]). */
    val folioMasked: String? = null,
) {
    /** Stable identity for dedup: ISIN wins, then folio+name, then symbol. */
    fun identityKey(): String? =
        isin?.uppercase()
            ?: folioMasked?.let { folio -> name?.let { "FOLIO:$folio:${it.trim().uppercase()}" } }
            ?: symbol?.trim()?.uppercase()
            ?: name?.trim()?.uppercase()
}

/**
 * One parsed transaction, before classification.
 *
 * Sign convention: [quantity] and [amount] are positive magnitudes and the
 * direction is carried by [type]. [amount] is the gross consideration
 * (quantity x price / units x NAV) when known; if the source only gives a
 * net amount, that value is stored and a warning says so. [charges] is a
 * positive magnitude when the source separates it, otherwise null.
 */
data class ParsedTransaction(
    val source: SourceKind,
    /** 1-based row/line in the source file, for review UI and error reports. */
    val sourceRow: Int? = null,
    /** Broker/registrar id (trade id, order id, ...), when the source has one. */
    val externalId: String? = null,
    val instrument: InstrumentRef = InstrumentRef(),
    /** Null when the source wording could not be mapped; see [rawType]. */
    val type: TxType? = null,
    val rawType: String? = null,
    val tradeDate: LocalDate? = null,
    val settlementDate: LocalDate? = null,
    val quantity: BigDecimal? = null,
    /** Per-unit price or NAV. */
    val price: BigDecimal? = null,
    val amount: BigDecimal? = null,
    val charges: BigDecimal? = null,
    /** ISO code; null when unknown (Indian broker formats imply "INR"). */
    val currency: String? = null,
    /** Demat / broker account reference, already masked. */
    val accountMasked: String? = null,
    val panMasked: String? = null,
    val notes: String? = null,
    /** 0.0..1.0 best-effort confidence; low values must be shown in review. */
    val confidence: Double = 1.0,
    val warnings: List<String> = emptyList(),
    /** Source fields for the review screen, PAN-sanitised. */
    val rawFields: Map<String, String> = emptyMap(),
) {
    /**
     * Printed running balance after this row, when the source states
     * one (MF CAS balance column, carried in [rawFields]). This is the
     * evidence that separates a page-break duplicate print (same
     * balance) from two identical same-day SIP mandates (balance
     * progresses 50 -> 100): both are real in the second case.
     */
    fun printedBalance(): BigDecimal? {
        val raw = rawFields.entries.firstOrNull { (key, _) ->
            key.lowercase().replace(Regex("""[^a-z]"""), "") in
                setOf("balance", "unitbalance", "balanceunits", "runningbalance")
        }?.value ?: return null
        return parseDecimal(raw)
    }

    /**
     * Deterministic content fingerprint for exact-duplicate detection.
     * BigDecimals are normalised so 10, 10.0 and 10.00 fingerprint equally.
     * The printed balance is part of the fingerprint: identical SIPs
     * whose balance progresses are distinct transactions, while a
     * page-break repeat prints the same balance and dedups.
     */
    fun fingerprint(): String {
        val parts = listOf(
            source.name,
            externalId?.trim()?.uppercase().orEmpty(),
            instrument.identityKey().orEmpty(),
            type?.name ?: rawType?.trim()?.uppercase().orEmpty(),
            tradeDate?.toString().orEmpty(),
            quantity.norm(),
            price.norm(),
            amount.norm(),
            currency?.uppercase().orEmpty(),
            printedBalance().norm(),
            // Account/folio are part of identity: identical trades in
            // two folios/accounts are two transactions, not duplicates.
            accountMasked?.trim()?.uppercase().orEmpty(),
            instrument.folioMasked?.trim()?.uppercase().orEmpty(),
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

private fun BigDecimal?.norm(): String =
    this?.stripTrailingZeros()?.toPlainString().orEmpty()

/** A position snapshot (CAS / holdings section), not a transaction. */
data class ParsedHolding(
    val source: SourceKind,
    val sourceRow: Int? = null,
    val instrument: InstrumentRef = InstrumentRef(),
    val quantity: BigDecimal? = null,
    val averageCost: BigDecimal? = null,
    /** Latest NAV / market price stated by the source, if any. */
    val price: BigDecimal? = null,
    val currentValue: BigDecimal? = null,
    val asOfDate: LocalDate? = null,
    val accountMasked: String? = null,
    val panMasked: String? = null,
    val confidence: Double = 1.0,
    val warnings: List<String> = emptyList(),
    val rawFields: Map<String, String> = emptyMap(),
)

/** Raw output of a parser, before dedup/conflict classification. */
data class ParseResult(
    val source: SourceKind,
    val transactions: List<ParsedTransaction> = emptyList(),
    val holdings: List<ParsedHolding> = emptyList(),
    val panMasked: String? = null,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val warnings: List<String> = emptyList(),
    /** Rows deliberately not imported (cancelled orders, totals, ...). */
    val skippedRows: Int = 0,
)

/** A transaction already in the ledger, as seen by dedup. No PAN, ever. */
data class ExistingTransaction(
    val id: String,
    val source: SourceKind,
    val externalId: String? = null,
    val instrument: InstrumentRef = InstrumentRef(),
    val type: TxType? = null,
    val tradeDate: LocalDate? = null,
    val quantity: BigDecimal? = null,
    val price: BigDecimal? = null,
    val amount: BigDecimal? = null,
    val currency: String? = null,
    /** Masked account/holder refs, when known, so identical trades in
     *  different folios/accounts are not mistaken for duplicates. */
    val accountMasked: String? = null,
    val panMasked: String? = null,
    /** Printed running balance after this row, when known (batch rows). */
    val balance: BigDecimal? = null,
    /** Fingerprint captured at commit time, if the ledger stored one. */
    val fingerprint: String? = null,
) {
    fun asParsed(): ParsedTransaction = ParsedTransaction(
        source = source,
        externalId = externalId,
        instrument = instrument,
        type = type,
        tradeDate = tradeDate,
        quantity = quantity,
        price = price,
        amount = amount,
        currency = currency,
        rawFields = balance?.let { mapOf("balance" to it.toPlainString()) }
            ?: emptyMap(),
    )

    fun effectiveFingerprint(): String = fingerprint ?: asParsed().fingerprint()
}

/** Classification of one preview row against the ledger and its own batch. */
sealed interface Classification {
    data object New : Classification

    /** Same transaction already present; importing again would double-count. */
    data class Duplicate(
        /** Ledger id, or `batch:<index>` when the twin is earlier in this file. */
        val existingId: String,
        val reason: String,
    ) : Classification

    /**
     * Looks like the same transaction but a material field differs.
     * Never auto-imported: the user resolves it in review.
     */
    data class Conflict(
        val existingId: String,
        val differingFields: List<String>,
        val reason: String,
    ) : Classification

    /**
     * A depository credit/debit that is the delivery of broker
     * trades already in the ledger (or earlier in this file):
     * importing it would double-count. [remainderQuantity] > 0 is
     * the part no broker trade explains — the user's question,
     * never auto-imported (see Settlement.kt).
     */
    data class Settled(
        val settledQuantity: BigDecimal,
        val remainderQuantity: BigDecimal,
        val allocations: List<SettlementAllocation>,
        val reason: String,
    ) : Classification {
        val fullySettled: Boolean get() = remainderQuantity.signum() == 0
    }
}

data class ClassifiedTransaction(
    val index: Int,
    val transaction: ParsedTransaction,
    val classification: Classification,
)

/** What the review screen shows. Building one has no side effects. */
data class ImportPreview(
    val source: SourceKind,
    /** Sanitised display name; never contains a PAN. */
    val fileName: String? = null,
    val transactions: List<ClassifiedTransaction> = emptyList(),
    val holdings: List<ParsedHolding> = emptyList(),
    val panMasked: String? = null,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val warnings: List<String> = emptyList(),
    val skippedRows: Int = 0,
) {
    val newCount: Int get() = transactions.count { it.classification is Classification.New }
    val duplicateCount: Int get() = transactions.count { it.classification is Classification.Duplicate }
    val conflictCount: Int get() = transactions.count { it.classification is Classification.Conflict }
    val settlesCount: Int get() = transactions.count { it.classification is Classification.Settled }
}
