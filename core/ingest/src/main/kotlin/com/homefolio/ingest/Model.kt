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

/**
 * Canonical AMC identity key: spelling variants of one fund house
 * ("Alpha Mutual Fund", "Alpha MF", "Alpha Asset Management
 * Company Ltd") are one AMC for folio/account identity
 * (cas_pdf.py:976 account_key mf_folio+amc). Display names are
 * unchanged; only identity comparisons/hashes use this key.
 */
fun canonicalAmcKey(amc: String?): String {
    val words = (amc ?: "").lowercase()
        .replace(Regex("[^a-z0-9]+"), " ").trim()
        .split(" ").filter { it.isNotEmpty() }
    val suffixes = setOf(
        "mutual", "fund", "house", "asset", "management",
        "company", "ltd", "limited", "mf", "amc", "the",
    )
    var end = words.size
    while (end > 0 && words[end - 1] in suffixes) end--
    val kept = words.take(end).filter { it != "the" }
    return kept.joinToString(" ").ifEmpty { "mutual fund" }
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
    // IDCW/dividend reinvestment: units credited, no external cash
    // flow, dividend income (Chavanni DIVIDEND_REINVEST). Distinct
    // from PURCHASE so the ledger marker survives ingest.
    DIVIDEND_REINVEST,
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
        // A reinvestment clawback is not a redemption; no opposite leg.
        DIVIDEND, DIVIDEND_REINVEST, INTEREST, CHARGE,
        CORPORATE_ACTION -> null
    }
}

data class InstrumentRef(
    val isin: String? = null,
    val symbol: String? = null,
    val name: String? = null,
    /** Mutual-fund folio, already masked by the parser (see [maskAccountRef]). */
    val folioMasked: String? = null,
    /**
     * Parser kind hint, Chavanni `instrument_kind_for_row` vocabulary
     * ("equity" / "etf" / "mutual_fund" / "sgb"), when the source
     * decides it (Zerodha segment MF -> mutual_fund/etf on AMFI).
     * Also mirrored into rawFields["kind"], the channel
     * StatementImport already reads.
     */
    val kind: String? = null,
    /** Listing exchange ("NSE"/"BSE"/"AMFI" for Coin MF), when known. */
    val exchange: String? = null,
    /**
     * Chavanni `inst_key` when the parser states it explicitly
     * (zerodha.py: inst_key = ISIN or EXCHANGE:SYMBOL with the
     * row exchange defaulting to NSE *even for the MF segment*,
     * while the instrument's exchange field is AMFI there).
     * Without it, an AMFI-exchange MF row would key AMFI:SYMBOL
     * and never dedup against its NSE:SYMBOL twin.
     */
    val instrumentKey: String? = null,
) {
    /**
     * Stable identity for dedup: an explicit parser inst_key wins,
     * then ISIN, then folio+name, then EXCHANGE:SYMBOL (so the
     * same symbol on NSE and BSE stays two instruments), then symbol.
     */
    fun identityKey(): String? =
        instrumentKey?.trim()?.uppercase()?.ifEmpty { null }
            ?: isin?.trim()?.uppercase()?.ifEmpty { null }
            ?: folioMasked?.let { folio -> name?.let { "FOLIO:$folio:${it.trim().uppercase()}" } }
            ?: symbol?.trim()?.uppercase()?.ifEmpty { null }?.let { sym ->
                exchange?.trim()?.uppercase()?.ifEmpty { null }
                    ?.let { exch -> "$exch:$sym" } ?: sym
            }
            ?: name?.trim()?.uppercase()?.ifEmpty { null }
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
    /**
     * Hash of the FULL account reference, taken before masking
     * (Chavanni account_key identity). The masked form alone
     * collides: client ids ABC1234 and XYZ1234 both mask to
     * XXX1234 but are different accounts, and dedup/account
     * matching must keep them apart. Never the raw reference.
     */
    val accountHash: String? = null,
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
     *
     * [TxType.DIVIDEND_REINVEST] fingerprints under its legacy
     * PURCHASE name: builds before the reinvest marker stored these
     * rows as purchases with that fingerprint, so re-importing the
     * same statement dedups against the legacy row instead of
     * double-counting the lot. (Retrofitting the marker onto a
     * legacy row still needs remove + re-import; see Migrations
     * v5 -> v6.) A genuine purchase identical in every fingerprint
     * field was already indistinguishable under the old scheme and
     * is separated by occurrence index within a batch, as before.
     */
    fun fingerprint(): String = fingerprintOf(
        listOf(
            source.name,
            externalId?.trim()?.uppercase().orEmpty(),
            instrument.identityKey().orEmpty(),
            fingerprintTypeName(),
            tradeDate?.toString().orEmpty(),
            quantity.norm(),
            price.norm(),
            amount.norm(),
            currency?.uppercase().orEmpty(),
            printedBalance().norm(),
            // Account/folio are part of identity: identical trades in
            // two folios/accounts are two transactions, not duplicates.
            // The full-reference hash wins over the masked form, whose
            // last-4 collides across accounts (ABC1234 vs XYZ1234).
            accountHash?.trim()?.lowercase()?.ifEmpty { null }
                ?: accountMasked?.trim()?.uppercase().orEmpty(),
            instrument.folioMasked?.trim()?.uppercase().orEmpty(),
            // AMC + folio/holder identity hashes + holding kind:
            // the same ISIN/folio mask under another AMC or holder
            // (or an opening lot vs a purchase) is a different row.
            canonicalAmcKey(rawFields["amc"]),
            rawFields["mfIdentityHash"]?.trim()?.lowercase().orEmpty(),
            rawFields["holderIdentityHash"]?.trim()?.lowercase()
                .orEmpty(),
            rawFields["holdingKind"]?.trim()?.lowercase().orEmpty(),
        ),
    )

    /**
     * Pre-identity fingerprint (before AMC/hash/holder/holdingKind
     * joined the parts), for re-import dedup against rows committed
     * by older builds whose stored dedup key is this form.
     */
    fun legacyFingerprint(): String = fingerprintOf(
        listOf(
            source.name,
            externalId?.trim()?.uppercase().orEmpty(),
            instrument.identityKey().orEmpty(),
            fingerprintTypeName(),
            tradeDate?.toString().orEmpty(),
            quantity.norm(),
            price.norm(),
            amount.norm(),
            currency?.uppercase().orEmpty(),
            printedBalance().norm(),
            accountMasked?.trim()?.uppercase().orEmpty(),
            instrument.folioMasked?.trim()?.uppercase().orEmpty(),
        ),
    )

    /** Type as fingerprinted; see [fingerprint] for the legacy form. */
    private fun fingerprintTypeName(): String = when (type) {
        TxType.DIVIDEND_REINVEST -> TxType.PURCHASE.name
        else -> type?.name ?: rawType?.trim()?.uppercase().orEmpty()
    }

    private fun fingerprintOf(parts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

private fun BigDecimal?.norm(): String =
    this?.stripTrailingZeros()?.toPlainString().orEmpty()

/** Chavanni number_format.normalized_decimal: plain, no trailing zeros. */
internal fun normalizedDecimalText(value: BigDecimal): String =
    if (value.signum() == 0) {
        "0"
    } else {
        value.stripTrailingZeros().toPlainString()
    }

/**
 * Chavanni ingest/models.py:90-118 `compute_dedup_key`, transliterated:
 * SHA-256 (first 32 hex) of
 * `TYPE|INSTRUMENT|date|abs(qty)|abs(amount)[|TRADE_ID upper][|CCY:xxx]`.
 * Price, source, account and description are NOT in the key; the
 * account scopes occurrence counting in preview instead. Null when a
 * key fact is unknown. MF purchase/redemption canonicalise to
 * BUY/SELL (Chavanni's Zerodha event_type is BUY/SELL even for the
 * MF segment; Homefolio stores PURCHASE/REDEMPTION there).
 */
fun chavanniDedupKey(
    type: TxType?,
    instrumentKey: String?,
    tradeDate: LocalDate?,
    quantity: BigDecimal?,
    amount: BigDecimal?,
    externalRef: String?,
    currency: String? = "INR",
): String? {
    val eventType = when (type) {
        TxType.BUY, TxType.PURCHASE -> "BUY"
        TxType.SELL, TxType.REDEMPTION -> "SELL"
        else -> type?.name ?: return null
    }
    val instrument = instrumentKey?.trim()?.uppercase()?.ifEmpty { null }
        ?: return null
    if (tradeDate == null || quantity == null || amount == null) return null
    val parts = mutableListOf(
        eventType,
        instrument,
        tradeDate.toString(),
        normalizedDecimalText(quantity.abs()),
        normalizedDecimalText(amount.abs()),
    )
    externalRef?.trim()?.uppercase()?.ifEmpty { null }?.let { parts += it }
    val cleanCcy = currency?.trim()?.uppercase()?.ifEmpty { null } ?: "INR"
    if (cleanCcy != "INR") parts += "CCY:$cleanCcy"
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.take(32)
}

fun ParsedTransaction.chavanniDedupKey(): String? = chavanniDedupKey(
    type, instrument.identityKey(), tradeDate, quantity, amount,
    externalId, currency,
)

fun ExistingTransaction.chavanniDedupKey(): String? = chavanniDedupKey(
    type, instrument.identityKey(), tradeDate, quantity, amount,
    externalId, currency,
)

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

/**
 * One side of a transaction the statement itself reverses
 * (Chavanni cas_pdf.py `_cancelled_event`, collected in
 * ParsedStatement.cancelled). Neither leg is emitted as a
 * committable transaction; the legs exist for cross-statement
 * matching: if an earlier statement already imported the
 * original leg, this statement proves it never settled and the
 * stored copy is marked for removal in preview (Pipeline).
 *
 * [accountKey] is Chavanni's account identity (AMC + folio
 * identity hash); [folioMasked]/[panMasked] are the masked refs
 * Homefolio's stored rows can actually be matched on, so
 * removal stays account-scoped without a raw folio/PAN.
 * [eventType] is the oracle mapped event_type (cas_pdf.py
 * TXN_MAP: BUY for a cancelled purchase/SIP/bonus, SELL for a
 * redemption, SWITCH_IN, TRANSFER_OUT for the reversal leg, ...);
 * [quantity]/[amount] are magnitudes.
 */
data class CancelledLeg(
    val accountKey: String,
    val instrumentKey: String,
    val eventType: String,
    val tradeDate: LocalDate?,
    val quantity: BigDecimal,
    val amount: BigDecimal,
    val folioMasked: String? = null,
    val panMasked: String? = null,
    /** AMC+folio identity hash (full, or the 8-char label suffix
     *  on stored rows); cancelled matching is scoped by it. */
    val mfIdentityHash: String? = null,
    val holderIdentityHash: String? = null,
)

/**
 * Ingest parser version, the second half of Chavanni's
 * already-imported key (`import_files.sha256 + parser_version`,
 * preview.py:828-837): the same file bytes committed under an
 * older parser version are NOT already-imported, so a parser
 * upgrade can re-read a file the old parser mishandled (row-level
 * dedup still protects the ledger). Bump this whenever a parser
 * change alters what a file yields.
 */
const val INGEST_PARSER_VERSION: String = "1"

/**
 * Identity of one committed import file for already-imported
 * detection: SHA-256 of the exact file bytes plus the parser
 * version that read them (Chavanni preview.py:834-837,
 * commit.py:864-877).
 */
data class FileImportKey(
    val fileHash: String,
    val parserVersion: String,
)

/**
 * Cancelled legs remembered from ONE committed folio-CAS import
 * (Chavanni commit.py:1715-1723 stores the counts in
 * `import_files.summary.$.cancelled`; common.py:518-541
 * `_cancelled_counts` reads them back). Grouping by import is
 * load-bearing: the suppressed count for a dedup key is the most
 * in any one statement, never the sum across statements, because
 * two statements covering the same reversal list the same leg.
 * Only legs of COMMITTED imports belong here; undoing the import
 * drops its memory with it.
 */
data class CancelledLegMemory(
    /** Import batch id the legs were committed with. */
    val importId: String,
    val legs: List<CancelledLeg>,
)

/** Raw output of a parser, before dedup/conflict classification. */
data class ParseResult(
    val source: SourceKind,
    val transactions: List<ParsedTransaction> = emptyList(),
    val holdings: List<ParsedHolding> = emptyList(),
    val panMasked: String? = null,
    /** File-level account identity, masked, when the source states one. */
    val accountMasked: String? = null,
    /** Hash of the full account reference (see [ParsedTransaction.accountHash]). */
    val accountHash: String? = null,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val warnings: List<String> = emptyList(),
    /** Rows deliberately not imported (cancelled orders, totals, ...). */
    val skippedRows: Int = 0,
    /** Statement-cancelled legs, for cross-statement matching. */
    val cancelled: List<CancelledLeg> = emptyList(),
)

/** A transaction already in the ledger, as seen by dedup.
 *  Masked refs only; a raw PAN never reaches dedup. */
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
    /** Hash of the full account reference, when the ledger stored it;
     *  distinguishes masked-form collisions (ABC1234 vs XYZ1234). */
    val accountHash: String? = null,
    val panMasked: String? = null,
    /** Printed running balance after this row, when known (batch rows). */
    val balance: BigDecimal? = null,
    /** Fingerprint captured at commit time, if the ledger stored one. */
    val fingerprint: String? = null,
    /**
     * Charges included in [amount] (buy: amount = gross + charges;
     * sell: amount = gross - charges), when the ledger stored
     * them. Lets cancelled-leg matching recover the gross amount
     * the statement printed.
     */
    val charges: BigDecimal? = null,
    /** Account identity hash carried from the stored account
     *  (label suffix), so cancelled matching stays folio-scoped
     *  even when two folios share a mask. */
    val mfIdentityHash: String? = null,
    val holderIdentityHash: String? = null,
    /**
     * Stored opening-balance row (oracle detail
     * opening_balance_only / demat_opening_balance): excluded
     * from cross-source matching, where a statement balance
     * is never a copy of a purchase (common.py:1343-1344).
     */
    val openingOnly: Boolean = false,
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
        accountMasked = accountMasked,
        accountHash = accountHash,
        panMasked = panMasked,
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

/**
 * A cancelled leg matched to a stored ledger row: committing the
 * preview removes (reverses) that stored copy, and undoing the
 * import restores it.
 */
data class CancelledMatch(
    val leg: CancelledLeg,
    /** Ledger id of the stored copy to remove. */
    val existingId: String,
    val reason: String,
)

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
    /** Statement-cancelled legs carried from the parse. */
    val cancelled: List<CancelledLeg> = emptyList(),
    /** Cancelled legs matched to stored rows for removal. */
    val cancelledMatches: List<CancelledMatch> = emptyList(),
    /** SHA-256 of the exact file bytes, when the caller hashed them. */
    val fileHash: String? = null,
    /** Parser version that read the file (see [INGEST_PARSER_VERSION]). */
    val parserVersion: String = INGEST_PARSER_VERSION,
    /**
     * This exact file (hash + parser version) was already
     * committed (Chavanni preview.already_imported): rows still
     * classify, but commit short-circuits and inserts nothing,
     * and cancelled-leg removals are not re-applied
     * (preview.py:1903, commit.py:724-732).
     */
    val alreadyImported: Boolean = false,
) {
    val newCount: Int get() = transactions.count { it.classification is Classification.New }
    val duplicateCount: Int get() = transactions.count { it.classification is Classification.Duplicate }
    val conflictCount: Int get() = transactions.count { it.classification is Classification.Conflict }
    val settlesCount: Int get() = transactions.count { it.classification is Classification.Settled }
    /** Stored rows this commit will remove as statement-cancelled. */
    val cancelledRemovalCount: Int get() = cancelledMatches.size
}
