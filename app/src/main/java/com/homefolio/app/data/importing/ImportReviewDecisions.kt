package com.homefolio.app.data.importing

import com.homefolio.app.data.mapper.ImportIdentityResolver
import com.homefolio.app.data.mapper.IngestLedgerMapper
import com.homefolio.app.data.mapper.MappingResult
import com.homefolio.ingest.Classification
import com.homefolio.ledger.ProjectionContext
import com.homefolio.ingest.ImportPreview
import com.homefolio.ingest.ParsedTransaction
import com.homefolio.ingest.TxType
import com.homefolio.model.Bonus
import com.homefolio.model.BusinessDates
import com.homefolio.model.Buy
import com.homefolio.model.DividendReinvest
import com.homefolio.model.LedgerEvent
import com.homefolio.model.OpeningLot
import com.homefolio.model.Reversal
import com.homefolio.model.Sell
import com.homefolio.model.Split
import com.homefolio.model.TransferIn
import com.homefolio.model.TransferOut
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.UUID

/**
 * Pure review-decision logic for import trust: per-row conflict choices,
 * editable needs-review rows, and the after-import reconciliation.
 *
 * Nothing here writes anywhere. The review screen collects decisions,
 * the state holder carries them, and the import repository executes
 * [planImportRows] inside its commit transaction. Keeping the rules
 * here (not in Compose, not in Room) is what makes them unit-testable
 * and identical for the Room and in-memory repositories.
 *
 * Crash-safety: every function tolerates malformed user text, missing
 * fields and unparseable ids by returning errors / defaults, never by
 * throwing. Unknown stays null; nothing is zero-filled.
 */

// ------------------------------------------------------------- conflicts

/** What the user chose for one conflict row. Default: keep existing. */
enum class RowConflictChoice {
    /** Keep the ledger row; do not import the statement row. */
    KEEP_EXISTING,

    /** Import the statement row alongside the existing row. */
    KEEP_BOTH,

    /**
     * The statement row corrects the ledger row: reverse the existing
     * event and import the statement row in its place.
     */
    REPLACE_EXISTING,
}

/**
 * The executable outcome of the review decisions for one preview.
 *
 * [insertIndexes] are preview indexes to map and insert.
 * [replaceExistingIds] maps a preview index to the ledger event a
 * REPLACE decision must reverse (absent for batch-internal conflicts,
 * where the earlier statement row is superseded instead — see
 * [supersededIndexes]).
 */
data class ImportRowPlan(
    val insertIndexes: Set<Int>,
    val replaceExistingIds: Map<Int, UUID>,
    val supersededIndexes: Set<Int>,
    val conflictsSkipped: Int,
    val conflictsKeptBoth: Int,
    val conflictsReplaced: Int,
    /**
     * Stored ledger rows the statement cancels, to reverse in
     * the commit transaction (undo restores them). Never
     * overlaps [replaceExistingIds] values.
     */
    val cancelledExistingIds: Set<UUID> = emptySet(),
    /** Settled rows released because their broker row will not insert:
     * index -> quantity to insert (remainder + released settlement). */
    val quantityOverrides: Map<Int, BigDecimal> = emptyMap(),
    /**
     * Pre-validation blockers (Chavanni common.py:137-181
     * `commit_blockers`): when non-empty the commit must not
     * execute — preview again or answer the named question.
     * Blocked rows are excluded from [insertIndexes] regardless.
     */
    val blockers: List<String> = emptyList(),
)

/**
 * Decide, per row, what a commit inserts.
 *
 * Rules: duplicates never insert; new rows insert unless excluded or
 * superseded; a conflict inserts only on an explicit keep-both /
 * replace choice for that row (or the legacy global keep-both flag,
 * used only when no per-row choice exists). Undecided conflicts keep
 * the existing ledger row — a conflict is never auto-imported.
 *
 * REPLACE is one-to-one (Chavanni commit.py:941-978): one ledger
 * row (or one earlier batch row) is replaced by at most one
 * statement row; a second claim, a target that is not a ledger id
 * or an earlier batch row being imported, or — when
 * [currentExistingIds] is supplied — a target that has left the
 * ledger since the preview (commit.py:1287-1305) is a blocker and
 * the row does not insert, instead of silently keeping both rows.
 * A partly-settled remainder is the depository question
 * (common.py:172-179): unanswered it blocks; excluding the row is
 * the Skip answer and naming it in [settledRemainderIndexes] is
 * the Add answer.
 */
fun planImportRows(
    preview: ImportPreview,
    choices: Map<Int, RowConflictChoice> = emptyMap(),
    legacyIncludeConflicts: Boolean = false,
    excludedIndexes: Set<Int> = emptySet(),
    currentExistingIds: Set<UUID>? = null,
    settledRemainderIndexes: Set<Int> = emptySet(),
): ImportRowPlan {
    if (preview.alreadyImported) {
        // Chavanni commit.py:724-732: an already-committed file
        // inserts nothing and re-applies no cancelled-leg
        // removals, whatever review answers were supplied.
        return ImportRowPlan(
            insertIndexes = emptySet(),
            replaceExistingIds = emptyMap(),
            supersededIndexes = emptySet(),
            conflictsSkipped = preview.conflictCount,
            conflictsKeptBoth = 0,
            conflictsReplaced = 0,
            cancelledExistingIds = emptySet(),
            blockers = emptyList(),
        )
    }
    val insert = linkedSetOf<Int>()
    val replaceIds = linkedMapOf<Int, UUID>()
    val superseded = linkedSetOf<Int>()
    val blockers = mutableListOf<String>()
    var skipped = 0
    var keptBoth = 0
    var replaced = 0

    val rowsByIndex = preview.transactions.associateBy { it.index }
    for (index in excludedIndexes.sorted()) {
        if (index !in rowsByIndex) {
            blockers += "Review exclusion names row $index, which is not " +
                "in this preview. Preview the file again."
        }
    }
    for (index in choices.keys.sorted()) {
        val row = rowsByIndex[index]
        when {
            row == null -> blockers += "Conflict answer names row $index, " +
                "which is not in this preview. Preview the file again."
            row.classification !is Classification.Conflict ->
                blockers += "Conflict answer names row $index, which is " +
                    "not a conflict in this preview. Preview the file again."
        }
    }
    for (index in settledRemainderIndexes.sorted()) {
        val row = rowsByIndex[index]
        if (row == null || row.classification !is Classification.Settled) {
            blockers += "Depository answer names row $index, which is " +
                "not a settled row in this preview. Preview the file again."
        }
    }

    for (row in preview.transactions) {
        when (val classification = row.classification) {
            Classification.New -> {
                if (row.index !in excludedIndexes) insert += row.index
            }

            is Classification.Duplicate -> {
                // An excluded duplicate is the user's Skip; it does
                // not block on staleness (core Pipeline skips
                // excluded rows before its stale checks too).
                if (row.index !in excludedIndexes) {
                    // Stale preview: the row this duplicate was held
                    // by has left the ledger (commit.py:857-902).
                    val ledgerId = runCatching {
                        UUID.fromString(classification.existingId)
                    }.getOrNull()
                    val batchIndex = classification.existingId
                        .removePrefix("batch:")
                        .takeIf {
                            classification.existingId.startsWith("batch:")
                        }?.toIntOrNull()
                    when {
                        batchIndex != null && (batchIndex >= row.index ||
                            batchIndex !in rowsByIndex) ->
                            blockers += "Row ${row.index} was a " +
                                "duplicate of batch row $batchIndex, " +
                                "which is not an earlier row of this " +
                                "preview. Preview the file again."
                        currentExistingIds != null && ledgerId != null &&
                            ledgerId !in currentExistingIds ->
                            blockers += "Row ${row.index} was a " +
                                "duplicate of a ledger row that is " +
                                "no longer there. Preview the file again."
                    }
                }
            }

            // Settled rows handled in the release pass below.
            is Classification.Settled -> Unit

            is Classification.Conflict -> {
                val choice = choices[row.index]
                    ?: if (legacyIncludeConflicts) {
                        RowConflictChoice.KEEP_BOTH
                    } else {
                        RowConflictChoice.KEEP_EXISTING
                    }
                if (row.index in excludedIndexes ||
                    choice == RowConflictChoice.KEEP_EXISTING
                ) {
                    skipped++
                    continue
                }
                when (choice) {
                    RowConflictChoice.KEEP_BOTH -> {
                        insert += row.index
                        keptBoth++
                    }
                    RowConflictChoice.REPLACE_EXISTING -> {
                        val existingId = classification.existingId
                        val ledgerId = runCatching {
                            UUID.fromString(existingId)
                        }.getOrNull()
                        val batchIndex = existingId.removePrefix("batch:")
                            .takeIf { existingId.startsWith("batch:") }
                            ?.toIntOrNull()
                        when {
                            ledgerId != null && ledgerId in replaceIds.values -> {
                                blockers += "Rows would replace the same " +
                                    "ledger row twice (row ${row.index} " +
                                    "is the second). Choose skip or " +
                                    "keep-both for one of them."
                                skipped++
                            }
                            ledgerId != null && currentExistingIds != null &&
                                ledgerId !in currentExistingIds -> {
                                blockers += "Row ${row.index} would " +
                                    "replace a ledger row that is no " +
                                    "longer there (changed or deleted " +
                                    "after the preview). Preview the " +
                                    "file again."
                                skipped++
                            }
                            ledgerId != null -> {
                                insert += row.index
                                replaced++
                                replaceIds[row.index] = ledgerId
                            }
                            batchIndex != null && batchIndex < row.index &&
                                batchIndex in insert &&
                                batchIndex !in superseded -> {
                                // Batch-internal conflict: replacing
                                // means the earlier statement row in
                                // this same file must not also insert.
                                insert += row.index
                                replaced++
                                superseded += batchIndex
                                insert -= batchIndex
                                // If the superseded row was itself
                                // replacing a ledger row, that
                                // replacement no longer happens.
                                if (replaceIds.remove(batchIndex) != null) {
                                    replaced--
                                }
                            }
                            else -> {
                                blockers += "Row ${row.index} would " +
                                    "replace \"$existingId\", which is " +
                                    "not a ledger row or an earlier " +
                                    "row being imported. Preview the " +
                                    "file again."
                                skipped++
                            }
                        }
                    }
                    RowConflictChoice.KEEP_EXISTING -> Unit // handled above
                }
            }
        }
    }
    // Settlement release: if the broker row(s) a settled depository
    // row delivers will not insert (excluded/superseded in this
    // batch), the settled quantity is released and the depository
    // row inserts for the released quantity, so units are not lost.
    // Allocations against pre-existing ledger trades stay settled.
    // The unexplained remainder inserts only on an explicit Add
    // answer; unanswered it blocks (see above) instead of being
    // silently included with a release or silently dropped.
    val quantityOverrides = linkedMapOf<Int, BigDecimal>()
    for (row in preview.transactions) {
        val classification = row.classification as? Classification.Settled
            ?: continue
        if (row.index in excludedIndexes) { skipped++; continue }
        var released = BigDecimal.ZERO
        for (alloc in classification.allocations) {
            val batchRefs = alloc.refs.mapNotNull {
                it.removePrefix("batch:").toIntOrNull()
            }
            if (batchRefs.isNotEmpty() &&
                batchRefs.none { it in insert }
            ) {
                released += alloc.quantity
            }
        }
        val remainderAnswered = row.index in settledRemainderIndexes
        if (classification.remainderQuantity.signum() > 0 &&
            !remainderAnswered
        ) {
            blockers += "Answer: choose Add or Skip for the unmatched " +
                "depository remainder on row ${row.index} " +
                "(${classification.reason}). Exclude the row to skip it."
        }
        val insertQty = released +
            if (remainderAnswered) {
                classification.remainderQuantity
            } else {
                BigDecimal.ZERO
            }
        if (insertQty.signum() > 0) {
            insert += row.index
            quantityOverrides[row.index] = insertQty
        } else {
            skipped++
        }
    }
    // Cancelled-leg removals (preview.cancelledMatches): the
    // stored copy is reversed in the same commit. A target a
    // REPLACE decision already reverses is not reversed twice;
    // a target that left the ledger since preview, or a claim
    // that is not a ledger id, blocks instead of silently
    // keeping a cancelled trade.
    val cancelledIds = linkedSetOf<UUID>()
    for (match in preview.cancelledMatches) {
        val ledgerId = runCatching {
            UUID.fromString(match.existingId)
        }.getOrNull()
        when {
            ledgerId == null -> blockers +=
                "A transaction this statement cancels names " +
                    "\"${match.existingId}\", which is not a ledger " +
                    "row. Preview the file again."
            ledgerId in replaceIds.values -> Unit
            ledgerId in cancelledIds -> blockers +=
                "This statement would remove the same ledger row " +
                    "twice. Preview the file again."
            currentExistingIds != null &&
                ledgerId !in currentExistingIds -> blockers +=
                "A transaction this statement cancels is no " +
                    "longer in the ledger. Preview the file again."
            else -> cancelledIds += ledgerId
        }
    }
    return ImportRowPlan(
        insertIndexes = insert,
        quantityOverrides = quantityOverrides,
        replaceExistingIds = replaceIds,
        supersededIndexes = superseded,
        conflictsSkipped = skipped,
        conflictsKeptBoth = keptBoth,
        conflictsReplaced = replaced,
        cancelledExistingIds = cancelledIds,
        blockers = blockers,
    )
}

// ---------------------------------------------------------- needs review

/**
 * One row the mapper could not turn into a ledger event. [fixableByEdit]
 * is false when editing date/quantity/amount cannot help (unknown type,
 * corporate action without a ratio, non-INR, unmatched instrument);
 * those rows can only be excluded in review and added manually later.
 */
data class NeedsReviewRow(
    val index: Int,
    val transaction: ParsedTransaction,
    val reasons: List<String>,
    val fixableByEdit: Boolean,
)

/**
 * Rows that need the user's answer before they can be added. Duplicates
 * are left out: they are already in the ledger, edit or not.
 */
fun needsReviewRows(
    preview: ImportPreview,
    resolver: ImportIdentityResolver,
): List<NeedsReviewRow> = preview.transactions.mapNotNull { row ->
    if (row.classification is Classification.Duplicate ||
        row.classification is Classification.Settled
    ) {
        return@mapNotNull null
    }
    val mapped = runCatching {
        IngestLedgerMapper.map(row.transaction, resolver.resolve(row.transaction))
    }.getOrNull()
    val needsReview = mapped as? MappingResult.NeedsReview ?: return@mapNotNull null
    NeedsReviewRow(
        index = row.index,
        transaction = row.transaction,
        reasons = needsReview.reasons,
        // The edit form can only change date/quantity/amount. A
        // negative price or charges value survives every edit
        // (validateNeedsReviewEdit copies them through), so the
        // mapper would send the row straight back to review —
        // calling it fixable would trap the user in a loop. Those
        // rows can only be excluded and added manually.
        fixableByEdit = (row.transaction.price?.signum() ?: 0) >= 0 &&
            (row.transaction.charges?.signum() ?: 0) >= 0 &&
            needsReview.reasons.all { reason ->
                val text = reason.lowercase()
                "quantity" in text || "amount" in text || "negative" in text
            },
    )
}

/**
 * The user's edit of one needs-review row, as typed. Text stays text
 * until [validateNeedsReviewEdit] parses it, so a half-typed value can
 * never reach the ledger. Blank means "not stated" (null), never zero.
 */
data class NeedsReviewEdit(
    val included: Boolean = true,
    val dateText: String = "",
    val quantityText: String = "",
    val amountText: String = "",
) {
    companion object {
        /** Pre-fill from the statement row so the user corrects, not retypes. */
        fun from(transaction: ParsedTransaction): NeedsReviewEdit = NeedsReviewEdit(
            included = true,
            dateText = transaction.tradeDate
                ?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) ?: "",
            quantityText = transaction.quantity
                ?.stripTrailingZeros()?.toPlainString() ?: "",
            amountText = transaction.amount
                ?.stripTrailingZeros()?.toPlainString() ?: "",
        )
    }
}

/**
 * Staged review answers for [rows]. A row editing cannot fix
 * (unknown type, ISIN-less/unmatched instrument, non-INR,
 * negative price/charges) starts excluded: it can never be
 * added from this statement, so it must never block Add for
 * the rows that can — the committed message counts it as
 * needs-review skipped, and it can be added manually later.
 * Fixable rows start included; an invalid edit blocks Add
 * until the user fixes or excludes it (a user-fixable exit).
 */
fun defaultReviewEdits(
    rows: List<NeedsReviewRow>,
): Map<Int, NeedsReviewEdit> = rows.associate { row ->
    row.index to NeedsReviewEdit.from(row.transaction)
        .copy(included = row.fixableByEdit)
}

data class EditValidation(
    /** The edited transaction, present only when [errors] is empty. */
    val transaction: ParsedTransaction?,
    val errors: List<String>,
    /** Non-blocking checks worth a second look (never silently applied). */
    val warnings: List<String> = emptyList(),
) {
    val isValid: Boolean get() = errors.isEmpty() && transaction != null
}

private val EDIT_DATE_FORMATS = listOf(
    DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT),
    DateTimeFormatter.ISO_LOCAL_DATE,
)

private fun parseEditDecimal(text: String): BigDecimal? {
    val cleaned = text.trim()
        .removePrefix("₹")
        .replace(",", "")
        .replace(" ", "")
    if (cleaned.isEmpty()) return null
    return runCatching { BigDecimal(cleaned) }.getOrNull()
}

private fun decimalPlaces(value: BigDecimal): Int =
    value.stripTrailingZeros().scale().coerceAtLeast(0)

/**
 * Validate one edit against the row it fixes. Required fields follow
 * the transaction type: quantity for buys/sells/transfers, amount for
 * dividend/interest/charge. A valid edit is marked in the row's
 * warnings so the ledger keeps the fact that a human corrected it.
 */
fun validateNeedsReviewEdit(
    original: ParsedTransaction,
    edit: NeedsReviewEdit,
    today: LocalDate = BusinessDates.today(),
): EditValidation {
    val errors = mutableListOf<String>()
    val warnings = mutableListOf<String>()

    var tradeDate: LocalDate? = null
    val dateText = edit.dateText.trim()
    if (dateText.isNotEmpty()) {
        tradeDate = EDIT_DATE_FORMATS.firstNotNullOfOrNull { format ->
            runCatching { LocalDate.parse(dateText, format) }.getOrNull()
        }
        when {
            tradeDate == null ->
                errors += "Date must look like 05/12/2026."
            tradeDate.isAfter(today) ->
                errors += "Date is in the future. Check the year."
            tradeDate.year < 1950 ->
                errors += "Date looks too old. Check the year."
        }
    }

    var quantity: BigDecimal? = null
    if (edit.quantityText.isNotBlank()) {
        quantity = parseEditDecimal(edit.quantityText)
        when {
            quantity == null ->
                errors += "Quantity must be a number, like 125.5."
            quantity.signum() <= 0 ->
                errors += "Quantity must be above zero."
            decimalPlaces(quantity) > 6 ->
                errors += "Quantity has too many decimal places."
        }
    }

    var amount: BigDecimal? = null
    if (edit.amountText.isNotBlank()) {
        amount = parseEditDecimal(edit.amountText)
        when {
            amount == null ->
                errors += "Amount must be a number, like 50000."
            amount.signum() <= 0 ->
                errors += "Amount must be above zero, or left blank if unknown."
            decimalPlaces(amount) > 2 ->
                errors += "Amount can have at most 2 decimal places."
        }
    }

    val type = original.type
    val needsQuantity = type != null && type in setOf(
        TxType.BUY, TxType.PURCHASE, TxType.DIVIDEND_REINVEST,
        TxType.SWITCH_IN,
        TxType.SELL, TxType.REDEMPTION, TxType.SWITCH_OUT,
        TxType.TRANSFER_IN, TxType.TRANSFER_OUT,
    )
    if (needsQuantity && quantity == null && edit.quantityText.isBlank()) {
        errors += "Quantity is needed to add this row. " +
            "Enter it, or exclude the row."
    }
    val needsAmount = type != null &&
        type in setOf(TxType.DIVIDEND, TxType.INTEREST, TxType.CHARGE)
    if (needsAmount && amount == null && edit.amountText.isBlank() &&
        !(type == TxType.CHARGE && original.charges != null)
    ) {
        errors += "Amount is needed to add this row. " +
            "Enter it, or exclude the row."
    }

    val price = original.price?.takeIf { it.signum() > 0 }
    if (errors.isEmpty() && quantity != null && amount != null && price != null) {
        val expected = quantity.multiply(price)
        val tolerance = maxOf(BigDecimal("2"), amount.multiply(BigDecimal("0.01")))
        if (expected.subtract(amount).abs() > tolerance) {
            warnings += "Quantity × price on the statement does not match " +
                "this amount. Charges can explain a small gap; " +
                "check both before committing."
        }
    }

    if (errors.isNotEmpty()) return EditValidation(null, errors, warnings)
    return EditValidation(
        transaction = original.copy(
            tradeDate = tradeDate,
            quantity = quantity,
            amount = amount,
            warnings = original.warnings + "Edited in review before import",
        ),
        errors = emptyList(),
        warnings = warnings,
    )
}

// --------------------------------------------------------- reconciliation

/** One holding as the statement closes it. Nulls are "not stated". */
data class StatementClosingLine(
    val instrumentId: UUID?,
    val name: String,
    val statementQuantity: BigDecimal?,
    val statementValue: BigDecimal?,
    val unitPrice: BigDecimal?,
)

enum class ReconciliationStatus { MATCHED, DIFFERS, UNKNOWN }

data class ReconciliationLine(
    val name: String,
    val statementQuantity: BigDecimal?,
    val ledgerQuantity: BigDecimal?,
    /** Ledger minus statement; null when either side is unknown. */
    val quantityDifference: BigDecimal?,
    val statementValue: BigDecimal?,
    /** Ledger quantity valued at the statement's own price. */
    val ledgerValue: BigDecimal?,
    /** Ledger minus statement; null when either side is unknown. */
    val valueDifference: BigDecimal?,
) {
    val differs: Boolean
        get() = (quantityDifference?.abs() ?: BigDecimal.ZERO) >
            QUANTITY_TOLERANCE ||
            (valueDifference?.abs() ?: BigDecimal.ZERO) > MONEY_TOLERANCE
}

/**
 * Statement closing total vs ledger total for the same holdings,
 * valued at the statement's prices so a price move cannot fake a
 * difference. Totals are null (unknown, never zero) when the statement
 * did not state a closing value for every holding. [explanation] is
 * plain words and carries no amounts, so it is safe to show while
 * amounts are hidden.
 */
data class ReconciliationSummary(
    val status: ReconciliationStatus,
    val statementTotal: BigDecimal?,
    val ledgerTotal: BigDecimal?,
    /** Ledger minus statement; null when either total is unknown. */
    val difference: BigDecimal?,
    val lines: List<ReconciliationLine>,
    val matchedCount: Int,
    val differingCount: Int,
    val explanation: String,
)

private val QUANTITY_TOLERANCE = BigDecimal("0.001")
private val MONEY_TOLERANCE = BigDecimal("1.00")

/**
 * Statement holdings as closing lines, resolved to ledger
 * instruments. Opening lots and snapshot-reconcile holdings
 * are not closing lines (the snapshot-reconcile quantity is
 * the opening balance; counting it beside the closing
 * snapshot would double the statement total); summary
 * holdings are closing lines.
 */
fun statementClosingLines(
    preview: ImportPreview,
    resolver: StatementIdentityResolver?,
): List<StatementClosingLine> = preview.holdings
    .filter {
        it.rawFields["holdingKind"] != "opening" &&
            it.rawFields["holdingKind"] != "snapshot-reconcile" &&
            it.rawFields["snapshotReconcile"] != "true"
    }
    .map { holding ->
    val unitPrice = holding.price?.takeIf { it.signum() > 0 }
        ?: holding.currentValue?.takeIf { it.signum() > 0 }?.let { value ->
            holding.quantity?.takeIf { it.signum() > 0 }?.let { qty ->
                value.divide(qty, 8, RoundingMode.HALF_UP)
            }
        }
    StatementClosingLine(
        instrumentId = resolver?.let {
            runCatching { it.resolve(holding)?.instrumentId }.getOrNull()
        },
        name = holding.instrument.name
            ?: holding.instrument.symbol
            ?: holding.instrument.isin
            ?: "Unknown instrument",
        statementQuantity = holding.quantity,
        statementValue = holding.currentValue,
        unitPrice = unitPrice,
    )
}

/**
 * Net quantity per instrument from ledger events, projected with the
 * same FIFO/ordering rules as the rest of the app (undated opening lots
 * precede dated corporate actions, splits/bonuses apply per account).
 * Instruments with no open quantity are absent, not zero.
 */
fun ledgerQuantities(
    events: List<LedgerEvent>,
    context: ProjectionContext = ProjectionContext(),
): Map<UUID, BigDecimal> =
    com.homefolio.ledger.HoldingsProjector.project(events, context = context).holdings
        .groupBy { it.key.instrumentId }
        .mapValues { (_, holdings) ->
            holdings.fold(BigDecimal.ZERO) { acc, holding -> acc.add(holding.quantity) }
        }

/**
 * Net quantity per (account, instrument) — folio-scoped, so
 * the same ISIN in two folios never explains each other.
 */
fun ledgerQuantitiesByAccount(
    events: List<LedgerEvent>,
    context: ProjectionContext = ProjectionContext(),
): Map<Pair<UUID, UUID>, BigDecimal> =
    com.homefolio.ledger.HoldingsProjector.project(events, context = context).holdings
        .groupBy { it.key.accountId to it.key.instrumentId }
        .mapValues { (_, holdings) ->
            holdings.fold(BigDecimal.ZERO) { acc, holding ->
                acc.add(holding.quantity)
            }
        }

/**
 * Unexplained opening remainder for one folio/scheme: the
 * opening units that must enter the ledger exactly once so
 * existing + inserted transactions + remainder reach the
 * statement closing quantity, capped at the opening balance
 * (excluded transactions are never recreated as opening
 * units) and floored at zero (re-import: existing already
 * reaches closing, remainder is zero — no closing+opening
 * double). Chavanni semantics: detailed CAS is snapshot
 * only; the ledger is transactions plus this remainder.
 */
fun unexplainedOpeningRemainder(
    openingQuantity: BigDecimal,
    closingQuantity: BigDecimal?,
    existingQuantity: BigDecimal,
    insertedNetQuantity: BigDecimal,
): BigDecimal {
    if (openingQuantity.signum() <= 0) return BigDecimal.ZERO
    val target = closingQuantity ?: openingQuantity
    val shortfall = target.subtract(existingQuantity)
        .subtract(insertedNetQuantity)
    if (shortfall.signum() <= 0) return BigDecimal.ZERO
    return minOf(openingQuantity, shortfall)
}

/**
 * Compare the statement's closing holdings with the ledger after the
 * import. Same-instrument lines (several folios) are added together
 * before comparing, because the ledger total is per instrument.
 */
fun reconcileStatement(
    closingLines: List<StatementClosingLine>,
    ledgerQuantities: Map<UUID, BigDecimal>,
    skippedRows: Int = 0,
    needsReviewSkipped: Int = 0,
    conflictsSkipped: Int = 0,
): ReconciliationSummary {
    if (closingLines.isEmpty()) {
        return ReconciliationSummary(
            status = ReconciliationStatus.UNKNOWN,
            statementTotal = null,
            ledgerTotal = null,
            difference = null,
            lines = emptyList(),
            matchedCount = 0,
            differingCount = 0,
            explanation = "This statement did not state a closing total, " +
                "so there is nothing to compare yet. The rows you " +
                "committed are in your ledger.",
        )
    }

    // Group by instrument (falling back to name) and sum each side.
    val grouped = closingLines.groupBy { it.instrumentId?.toString() ?: it.name }
    val lines = grouped.values.map { group ->
        val first = group.first()
        val statementQuantity = group.mapNotNull { it.statementQuantity }
            .takeIf { it.size == group.size }
            ?.fold(BigDecimal.ZERO, BigDecimal::add)
        val statementValue = group.mapNotNull { it.statementValue }
            .takeIf { it.size == group.size }
            ?.fold(BigDecimal.ZERO, BigDecimal::add)
        val unitPrice = first.unitPrice
        val ledgerQuantity = first.instrumentId?.let {
            ledgerQuantities[it] ?: BigDecimal.ZERO
        }
        val ledgerValue = if (ledgerQuantity != null && unitPrice != null) {
            ledgerQuantity.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP)
        } else {
            null
        }
        ReconciliationLine(
            name = first.name,
            statementQuantity = statementQuantity,
            ledgerQuantity = ledgerQuantity,
            quantityDifference = if (statementQuantity != null &&
                ledgerQuantity != null
            ) {
                ledgerQuantity.subtract(statementQuantity)
            } else {
                null
            },
            statementValue = statementValue,
            ledgerValue = ledgerValue,
            valueDifference = if (statementValue != null && ledgerValue != null) {
                ledgerValue.subtract(statementValue)
            } else {
                null
            },
        )
    }.sortedWith(
        compareByDescending<ReconciliationLine> { it.differs }
            .thenBy { it.name.lowercase() },
    )

    val differing = lines.filter { it.differs }
    val comparable = lines.filter {
        it.quantityDifference != null || it.valueDifference != null
    }
    val statementTotal = lines.mapNotNull { it.statementValue }
        .takeIf { it.size == lines.size }
        ?.fold(BigDecimal.ZERO, BigDecimal::add)
    val ledgerTotal = lines.mapNotNull { it.ledgerValue }
        .takeIf { it.size == lines.size }
        ?.fold(BigDecimal.ZERO, BigDecimal::add)
    val difference = if (statementTotal != null && ledgerTotal != null) {
        ledgerTotal.subtract(statementTotal)
    } else {
        null
    }

    val status = when {
        comparable.isEmpty() -> ReconciliationStatus.UNKNOWN
        differing.isNotEmpty() ||
            (difference?.abs() ?: BigDecimal.ZERO) > MONEY_TOLERANCE ->
            ReconciliationStatus.DIFFERS
        else -> ReconciliationStatus.MATCHED
    }

    val explanation = buildString {
        when (status) {
            ReconciliationStatus.MATCHED -> append(
                "Your ledger now matches the statement closing total " +
                    "for ${lines.size} " +
                    (if (lines.size == 1) "holding." else "holdings."),
            )
            ReconciliationStatus.DIFFERS -> {
                val direction = when {
                    difference == null -> null
                    difference.signum() > 0 -> "higher"
                    difference.signum() < 0 -> "lower"
                    else -> null
                }
                append(
                    if (direction != null) {
                        "Your ledger total for these holdings is $direction " +
                            "than the statement closing total. "
                    } else {
                        "Some holdings do not match the statement. "
                    },
                )
                append(
                    "${differing.size} of ${lines.size} " +
                        (if (lines.size == 1) "holding differs" else "holdings differ") +
                        " — see the list below. This can happen when the " +
                        "ledger also holds the same fund in another folio " +
                        "or account, when earlier imports or manual entries " +
                        "cover part of the position, or when rows were " +
                        "skipped in review.",
                )
            }
            ReconciliationStatus.UNKNOWN -> append(
                "The statement did not state closing values for every " +
                    "holding, so the totals cannot be compared. " +
                    "Quantities were checked where the statement gave them.",
            )
        }
        val notes = mutableListOf<String>()
        if (needsReviewSkipped > 0) {
            notes += "$needsReviewSkipped " +
                if (needsReviewSkipped == 1) {
                    "row that needed review was not added"
                } else {
                    "rows that needed review were not added"
                }
        }
        if (conflictsSkipped > 0) {
            notes += "$conflictsSkipped " +
                if (conflictsSkipped == 1) {
                    "conflict kept the existing ledger row"
                } else {
                    "conflicts kept the existing ledger row"
                }
        }
        if (skippedRows > 0) {
            notes += "$skippedRows statement " +
                if (skippedRows == 1) {
                    "row was skipped while reading"
                } else {
                    "rows were skipped while reading"
                }
        }
        // Never suppress this when MATCHED: a matched total alongside
        // skipped rows is exactly when the user needs to know some
        // rows were not added, or "matched" reads as "all imported".
        if (notes.isNotEmpty()) {
            append(" Also: ").append(notes.joinToString("; ")).append(".")
        }
    }

    return ReconciliationSummary(
        status = status,
        statementTotal = statementTotal,
        ledgerTotal = ledgerTotal,
        difference = difference,
        lines = lines,
        matchedCount = comparable.size - differing.size,
        differingCount = differing.size,
        explanation = explanation,
    )
}

/** Same event under new metadata (undo restoring a replaced row). */
fun LedgerEvent.withMeta(newMeta: com.homefolio.model.EventMeta): LedgerEvent =
    when (this) {
        is Buy -> copy(meta = newMeta)
        is DividendReinvest -> copy(meta = newMeta)
        is Sell -> copy(meta = newMeta)
        is com.homefolio.model.Dividend -> copy(meta = newMeta)
        is com.homefolio.model.Interest -> copy(meta = newMeta)
        is com.homefolio.model.Fee -> copy(meta = newMeta)
        is Split -> copy(meta = newMeta)
        is Bonus -> copy(meta = newMeta)
        is OpeningLot -> copy(meta = newMeta)
        is TransferIn -> copy(meta = newMeta)
        is TransferOut -> copy(meta = newMeta)
        is Reversal -> copy(meta = newMeta)
    }
