package com.homefolio.ingest

import java.math.BigDecimal
import java.util.UUID

/**
 * Preview -> review -> commit -> undo pipeline.
 *
 * This module never writes to a ledger. It classifies a [ParseResult]
 * against existing ledger rows ([buildPreview]), turns the user's review
 * decisions into a [CommitPlan] the app executes in one DB transaction,
 * and derives an [UndoToken]/[UndoPlan] from what was committed so the
 * whole import can be reversed.
 */

data class DedupConfig(
    /** Amount/price differences at or below this are rounding, not conflict. */
    val moneyTolerance: BigDecimal = BigDecimal("0.01"),
    val quantityTolerance: BigDecimal = BigDecimal("0.000001"),
)

fun interface IdGenerator {
    fun nextId(): String
}

object UuidIdGenerator : IdGenerator {
    override fun nextId(): String = UUID.randomUUID().toString()
}

private fun BigDecimal?.differsFrom(other: BigDecimal?, tolerance: BigDecimal): Boolean =
    this != null && other != null && subtract(other).abs() > tolerance

private fun BigDecimal?.equalsWithin(other: BigDecimal?, tolerance: BigDecimal): Boolean =
    this != null && other != null && subtract(other).abs() <= tolerance

/**
 * Classify every parsed transaction as New / Duplicate / Conflict against
 * [existing] and against earlier rows in the same batch (a file that lists
 * a trade twice must not double-import it).
 *
 * Rules, in order:
 *  1. Same source + external id: identical material fields -> Duplicate,
 *     differing material fields -> Conflict.
 *  2. Identical content fingerprint -> Duplicate.
 *  3. Same instrument + date + type + quantity and amount/price equal
 *     within tolerance -> Duplicate, even across sources (the same
 *     purchase in a Groww export and a CAS is one purchase). Identical
 *     trades in different folios/accounts/PANs are not duplicates.
 *  4. Same instrument + date + type + quantity but price/amount differs
 *     beyond tolerance -> Conflict (likely a corrected statement).
 *  5. Same instrument + date + type + amount but quantity differs -> Conflict.
 *  6. Otherwise New. Rows too incomplete to match anything are New with
 *     their parse warnings; review decides.
 *
 * Occurrence-aware: a ledger row already matched as a duplicate is
 * consumed, so a file carrying two copies against one ledger copy
 * yields one Duplicate and one New (the extra copy), not two
 * duplicates. Batch rows only join the pool when they will insert
 * (New/Conflict), for the same reason.
 */
fun buildPreview(
    result: ParseResult,
    fileName: String? = null,
    existing: List<ExistingTransaction> = emptyList(),
    config: DedupConfig = DedupConfig(),
): ImportPreview {
    val classified = mutableListOf<ClassifiedTransaction>()
    // Earlier batch rows participate as pseudo-existing rows.
    val batchAsExisting = mutableListOf<ExistingTransaction>()
    val consumedExistingIds = mutableSetOf<String>()

    for ((index, tx) in result.transactions.withIndex()) {
        val pool = existing + batchAsExisting
        val classification = classify(tx, pool, config, consumedExistingIds)
        classified += ClassifiedTransaction(index, tx, classification)
        if (classification is Classification.Duplicate) {
            // The matched row is used up, and this duplicate row itself
            // must not become a duplicate target for a later extra copy.
            // Both remain visible for conflict detection (a corrected
            // copy in the same file is still a conflict).
            consumedExistingIds += classification.existingId
            consumedExistingIds += "batch:$index"
        }
        batchAsExisting += ExistingTransaction(
            id = "batch:$index",
            source = tx.source,
            externalId = tx.externalId,
            instrument = tx.instrument,
            type = tx.type,
            tradeDate = tx.tradeDate,
            quantity = tx.quantity,
            price = tx.price,
            amount = tx.amount,
            currency = tx.currency,
            accountMasked = tx.accountMasked,
            panMasked = tx.panMasked,
            balance = tx.printedBalance(),
            fingerprint = tx.fingerprint(),
        )
    }

    return ImportPreview(
        source = result.source,
        fileName = sanitizeFileName(fileName),
        transactions = classified,
        holdings = dedupeHoldings(result.holdings.map(::finishHolding)),
        panMasked = result.panMasked
            ?: result.transactions.firstNotNullOfOrNull { it.panMasked },
        periodStart = result.periodStart,
        periodEnd = result.periodEnd,
        warnings = result.warnings.map(::maskPansInText),
        skippedRows = result.skippedRows,
    )
}

/**
 * True when both sides name a folio/account/PAN and they differ.
 * Comparison is on the FULL masked identity, never the last 4 digits:
 * folios "XXX5678" and "XXXXX5678" and PANs "XXXXX1234F" vs
 * "XXXXX1234K" are different holders, and an identical SIP in the
 * other folio must not be swallowed as a duplicate. Only cosmetic
 * differences are normalised (case, spaces, label prefixes, bullet
 * masks read as X); a genuinely different mask length still differs,
 * which errs toward keeping both rows for review.
 */
private fun differentHolder(tx: ParsedTransaction, candidate: ExistingTransaction): Boolean {
    fun holderKey(value: String?): String? {
        if (value.isNullOrBlank()) return null
        var key = value.uppercase()
            .replace(Regex("""[•·*]"""), "X")
            .replace(Regex("""[^A-Z0-9]"""), "")
        for (label in listOf("FOLIONO", "FOLIO", "ACCOUNTNO", "ACCOUNT", "CLIENTID", "CLIENT", "BOID", "DPID", "PAN")) {
            if (key.startsWith(label) && key.length > label.length) {
                key = key.removePrefix(label)
                break
            }
        }
        return key.ifEmpty { null }
    }
    fun differs(a: String?, b: String?): Boolean {
        val keyA = holderKey(a)
        val keyB = holderKey(b)
        return keyA != null && keyB != null && keyA != keyB
    }
    return differs(tx.instrument.folioMasked, candidate.instrument.folioMasked) ||
        differs(tx.accountMasked, candidate.accountMasked) ||
        differs(tx.panMasked, candidate.panMasked)
}

/**
 * Exact-duplicate holding snapshots (a repeated folio page, a section
 * printed twice) collapse to one. Identity includes folio/account/PAN
 * and as-of date, so the same ISIN in two folios stays two holdings.
 */
private fun dedupeHoldings(holdings: List<ParsedHolding>): List<ParsedHolding> {
    val seen = mutableSetOf<String>()
    return holdings.filter { holding ->
        val key = listOf(
            holding.source.name,
            holding.instrument.identityKey().orEmpty(),
            holding.instrument.folioMasked.orEmpty(),
            holding.accountMasked.orEmpty(),
            holding.panMasked.orEmpty(),
            holding.quantity?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.price?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.currentValue?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.asOfDate?.toString().orEmpty(),
        ).joinToString("|")
        seen.add(key)
    }
}

private fun classify(
    tx: ParsedTransaction,
    pool: List<ExistingTransaction>,
    config: DedupConfig,
    consumedIds: Set<String> = emptySet(),
): Classification {
    // 1. External id match (same source only: ids collide across brokers).
    //    A consumed match can still conflict (corrected copy), but an
    //    identical consumed match is an extra copy, not a duplicate.
    if (!tx.externalId.isNullOrBlank()) {
        val matches = pool.filter {
            it.source == tx.source && !differentHolder(tx, it) &&
                it.externalId?.trim()?.equals(tx.externalId.trim(), ignoreCase = true) == true
        }
        val match = matches.firstOrNull { it.id !in consumedIds }
            ?: matches.firstOrNull { differingFields(tx, it, config).isNotEmpty() }
        if (match != null) {
            val differing = differingFields(tx, match, config)
            return if (differing.isEmpty()) {
                Classification.Duplicate(match.id, "Same ${tx.source} external id ${tx.externalId}")
            } else {
                Classification.Conflict(
                    match.id,
                    differing,
                    "Same external id ${tx.externalId} but ${differing.joinToString()} differ(s)",
                )
            }
        }
    }

    // 2. Exact content fingerprint (same holder only: two folios can
    //    legitimately hold identical same-day SIPs).
    val fingerprint = tx.fingerprint()
    pool.firstOrNull {
        it.id !in consumedIds &&
            it.effectiveFingerprint() == fingerprint && !differentHolder(tx, it)
    }?.let {
        return Classification.Duplicate(it.id, "Identical instrument/date/type/quantity/price/amount")
    }

    // 3/4. Near matches -> conflict.
    val identity = tx.instrument.identityKey()
    if (identity != null && tx.tradeDate != null && tx.type != null) {
        val canonicalType = tx.type.canonicalForMatch()
        for (candidate in pool) {
            if (differentHolder(tx, candidate)) continue
            if (candidate.instrument.identityKey() != identity) continue
            if (candidate.tradeDate != tx.tradeDate ||
                candidate.type?.canonicalForMatch() != canonicalType
            ) continue
            // A progressing printed balance proves two identical rows
            // are both real (two SIP mandates); only a repeat with the
            // same balance is a duplicate print. Skip such candidates
            // entirely - they are distinct, not conflicts.
            val balanceDiffers = tx.printedBalance()
                .differsFrom(candidate.balance, config.quantityTolerance)
            if (balanceDiffers) continue
            val currencyDiffers = tx.currency != null && candidate.currency != null &&
                !tx.currency.equals(candidate.currency, ignoreCase = true)
            val sameQuantity = tx.quantity.equalsWithin(candidate.quantity, config.quantityTolerance)
            val sameAmount = tx.amount.equalsWithin(candidate.amount, config.moneyTolerance)
            val priceDiffers = tx.price.differsFrom(candidate.price, config.moneyTolerance)
            val amountDiffers = tx.amount.differsFrom(candidate.amount, config.moneyTolerance)
            val quantityDiffers = tx.quantity.differsFrom(candidate.quantity, config.quantityTolerance)
            val samePrice = tx.price.equalsWithin(candidate.price, config.moneyTolerance)
            when {
                // Same numbers in a different currency are not the same
                // transaction; surface as a conflict for review rather
                // than deduping a USD row against an INR row.
                currencyDiffers && (sameQuantity || sameAmount) ->
                    return Classification.Conflict(
                        candidate.id,
                        differingFields(tx, candidate, config),
                        "Same instrument/date/type but currency differs " +
                            "(${candidate.currency} vs ${tx.currency})",
                    )
                // Identical material fields, possibly from another
                // source (Groww vs CAS, broker vs generic CSV): one
                // transaction, not two. Cash rows have no quantity, so
                // amount equality alone decides there.
                candidate.id !in consumedIds &&
                    ((sameQuantity && (sameAmount || samePrice) && !priceDiffers && !amountDiffers) ||
                        (tx.quantity == null && candidate.quantity == null && sameAmount &&
                            !priceDiffers)) ->
                    return Classification.Duplicate(
                        candidate.id,
                        "Same instrument/date/type/quantity/amount as an existing row",
                    )
                sameQuantity && (priceDiffers || amountDiffers) -> return Classification.Conflict(
                    candidate.id,
                    differingFields(tx, candidate, config),
                    "Same instrument/date/type/quantity but price/amount differ",
                )
                sameAmount && quantityDiffers -> return Classification.Conflict(
                    candidate.id,
                    differingFields(tx, candidate, config),
                    "Same instrument/date/type/amount but quantity differs",
                )
            }
        }
    }
    return Classification.New
}

private fun TxType.canonicalForMatch(): TxType = when (this) {
    // A switch leg lands in the ledger as a buy/sell; match it as one.
    TxType.PURCHASE, TxType.SWITCH_IN -> TxType.BUY
    TxType.REDEMPTION, TxType.SWITCH_OUT -> TxType.SELL
    else -> this
}

private fun differingFields(
    tx: ParsedTransaction,
    existing: ExistingTransaction,
    config: DedupConfig,
): List<String> {
    val differing = mutableListOf<String>()
    if (tx.instrument.identityKey() != existing.instrument.identityKey()) differing += "instrument"
    if (tx.type?.canonicalForMatch() != existing.type?.canonicalForMatch()) differing += "type"
    if (tx.tradeDate != existing.tradeDate) differing += "tradeDate"
    if (tx.quantity.differsFrom(existing.quantity, config.quantityTolerance)) differing += "quantity"
    if (tx.price.differsFrom(existing.price, config.moneyTolerance)) differing += "price"
    if (tx.amount.differsFrom(existing.amount, config.moneyTolerance)) differing += "amount"
    if (tx.currency != null && existing.currency != null &&
        !tx.currency.equals(existing.currency, ignoreCase = true)
    ) {
        differing += "currency"
    }
    if (tx.printedBalance().differsFrom(existing.balance, config.quantityTolerance)) {
        differing += "balance"
    }
    return differing
}

// ---------------------------------------------------------------------------
// Commit planning
// ---------------------------------------------------------------------------

enum class ConflictResolution {
    /** Keep the ledger row; do not import the preview row. */
    SKIP,

    /** Import alongside the existing row (user says they are distinct). */
    IMPORT_AS_NEW,

    /** Replace the existing row with the preview row (corrected statement). */
    REPLACE_EXISTING,
}

data class CommitOptions(
    /** Per preview index; unresolved conflicts default to SKIP. */
    val conflictResolutions: Map<Int, ConflictResolution> = emptyMap(),
    /** Preview indexes the user unchecked in review. */
    val excludedIndexes: Set<Int> = emptySet(),
    /** Import duplicates anyway (rare; user explicitly forced it). */
    val includeDuplicates: Boolean = false,
    /**
     * Import rows that are not yet classifiable (type or trade date
     * missing, or zero confidence). Default false: such rows are
     * NeedsReview and are excluded from the commit plan until the
     * user classifies/dates them, instead of inserting garbage.
     */
    val includeNeedsReview: Boolean = false,
)

sealed interface PlannedAction {
    data object Insert : PlannedAction
    data class Replace(val existingId: String) : PlannedAction
}

data class PlannedEntry(
    val previewIndex: Int,
    val transaction: ParsedTransaction,
    val action: PlannedAction,
)

data class SkippedEntry(
    val previewIndex: Int,
    val reason: String,
)

/**
 * Everything the app needs to commit an import atomically, plus the data
 * required to undo it later. [replacedSnapshots] must be persisted with the
 * commit (they are the pre-import state undo restores).
 */
data class CommitPlan(
    val commitId: String,
    val source: SourceKind,
    val fileName: String?,
    val entries: List<PlannedEntry>,
    val skipped: List<SkippedEntry>,
    val holdings: List<ParsedHolding>,
    val replacedSnapshots: List<ExistingTransaction>,
)

fun buildCommitPlan(
    preview: ImportPreview,
    existing: List<ExistingTransaction> = emptyList(),
    options: CommitOptions = CommitOptions(),
    idGenerator: IdGenerator = UuidIdGenerator,
): CommitPlan {
    val entries = mutableListOf<PlannedEntry>()
    val skipped = mutableListOf<SkippedEntry>()
    val replaced = mutableListOf<ExistingTransaction>()
    val existingById = existing.associateBy { it.id }

    for (row in preview.transactions) {
        if (row.index in options.excludedIndexes) {
            skipped += SkippedEntry(row.index, "Excluded by user in review")
            continue
        }
        val tx = row.transaction
        if (!options.includeNeedsReview &&
            (tx.type == null || tx.tradeDate == null || tx.confidence <= 0.0)
        ) {
            val missing = listOfNotNull(
                if (tx.type == null) "type not recognised" else null,
                if (tx.tradeDate == null) "trade date missing" else null,
                if (tx.confidence <= 0.0) "zero confidence" else null,
            ).joinToString(", ")
            skipped += SkippedEntry(
                row.index,
                "Needs review ($missing); excluded from commit by default",
            )
            continue
        }
        when (val classification = row.classification) {
            Classification.New ->
                entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)

            is Classification.Duplicate -> if (options.includeDuplicates) {
                entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)
            } else {
                skipped += SkippedEntry(row.index, "Duplicate of ${classification.existingId}: ${classification.reason}")
            }

            is Classification.Conflict -> when (
                options.conflictResolutions[row.index] ?: ConflictResolution.SKIP
            ) {
                ConflictResolution.SKIP ->
                    skipped += SkippedEntry(row.index, "Unresolved conflict with ${classification.existingId}")

                ConflictResolution.IMPORT_AS_NEW ->
                    entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)

                ConflictResolution.REPLACE_EXISTING -> {
                    val snapshot = existingById[classification.existingId]
                    if (snapshot == null) {
                        // Batch-internal conflict: nothing in the ledger to
                        // replace, so this degrades to a plain insert and
                        // the earlier batch row should be excluded by user.
                        entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)
                    } else {
                        replaced += snapshot
                        entries += PlannedEntry(
                            row.index, row.transaction,
                            PlannedAction.Replace(classification.existingId),
                        )
                    }
                }
            }
        }
    }

    return CommitPlan(
        commitId = idGenerator.nextId(),
        source = preview.source,
        fileName = preview.fileName,
        entries = entries,
        skipped = skipped,
        holdings = preview.holdings,
        replacedSnapshots = replaced,
    )
}

// ---------------------------------------------------------------------------
// Undo
// ---------------------------------------------------------------------------

/**
 * Persist this with the commit. [insertedIds] are the ledger ids the app
 * assigned to [CommitPlan.entries] inserts (in entry order, or all entry
 * ids for replaces the new row id); fingerprints let undo verify it is
 * deleting what this import added, not a later edit.
 */
data class UndoToken(
    val commitId: String,
    val source: SourceKind,
    val insertedIds: List<String>,
    val insertedFingerprints: List<String>,
    val replacedSnapshots: List<ExistingTransaction>,
)

fun undoTokenFor(plan: CommitPlan, insertedIds: List<String>): UndoToken {
    require(insertedIds.size == plan.entries.size) {
        "insertedIds (${insertedIds.size}) must align with plan entries (${plan.entries.size})"
    }
    return UndoToken(
        commitId = plan.commitId,
        source = plan.source,
        insertedIds = insertedIds,
        insertedFingerprints = plan.entries.map { it.transaction.fingerprint() },
        replacedSnapshots = plan.replacedSnapshots,
    )
}

enum class UndoStrategy {
    /** Delete inserted rows and restore replaced snapshots. */
    DELETE_AND_RESTORE,

    /** Append opposite-leg reversal transactions (append-only ledgers). */
    APPEND_REVERSALS,
}

data class UndoPlan(
    val commitId: String,
    val strategy: UndoStrategy,
    /** Ledger ids to delete (DELETE_AND_RESTORE). */
    val deleteIds: List<String> = emptyList(),
    /** Pre-import rows to restore (DELETE_AND_RESTORE). */
    val restore: List<ExistingTransaction> = emptyList(),
    /** Opposite-leg transactions to append (APPEND_REVERSALS). */
    val reversals: List<ParsedTransaction> = emptyList(),
    /** Entries that could not be reversed automatically; needs user action. */
    val warnings: List<String> = emptyList(),
)

/**
 * Build the undo for a committed plan. For [UndoStrategy.APPEND_REVERSALS]
 * the original [plan] is required (a token alone does not carry enough
 * detail to build reversal legs); replaced rows additionally need their
 * snapshot re-inserted, which is reported in [UndoPlan.restore].
 */
fun buildUndoPlan(
    token: UndoToken,
    strategy: UndoStrategy = UndoStrategy.DELETE_AND_RESTORE,
    plan: CommitPlan? = null,
): UndoPlan = when (strategy) {
    UndoStrategy.DELETE_AND_RESTORE -> UndoPlan(
        commitId = token.commitId,
        strategy = strategy,
        deleteIds = token.insertedIds,
        restore = token.replacedSnapshots,
    )

    UndoStrategy.APPEND_REVERSALS -> {
        require(plan != null && plan.commitId == token.commitId) {
            "APPEND_REVERSALS undo needs the original CommitPlan for this token"
        }
        val warnings = mutableListOf<String>()
        val reversals = plan.entries.mapNotNull { entry ->
            val tx = entry.transaction
            val reversedType = tx.type?.reversed()
            if (reversedType == null) {
                warnings += "Preview row ${entry.previewIndex} (${tx.type ?: tx.rawType ?: "unknown type"}) " +
                    "has no automatic reversal; delete it manually"
                null
            } else {
                tx.copy(
                    type = reversedType,
                    rawType = "Reversal of ${tx.rawType ?: tx.type}",
                    externalId = "undo:${token.commitId}:${tx.fingerprint().take(16)}",
                    notes = listOfNotNull(tx.notes, "Undo of import ${token.commitId}")
                        .joinToString("; "),
                    confidence = 1.0,
                    warnings = emptyList(),
                )
            }
        }
        UndoPlan(
            commitId = token.commitId,
            strategy = strategy,
            restore = token.replacedSnapshots,
            reversals = reversals,
            warnings = warnings,
        )
    }
}
