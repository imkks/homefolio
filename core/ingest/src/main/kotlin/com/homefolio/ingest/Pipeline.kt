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
 * Occurrence-aware and globally assigned against the ledger: exact
 * duplicates are reserved over the whole file first, then near
 * duplicates and conflicts are assigned one-to-one against the
 * unreserved ledger rows (see buildPreview body), so a file
 * carrying two copies against one ledger copy yields one Duplicate
 * and one New (the extra copy), and an early row cannot steal a
 * later row's only candidate. Only then are rows matched against
 * earlier rows of the same file, and only against earlier rows
 * that are themselves New: a row already explained by the ledger
 * is not a second explanation for the next copy (that was the
 * occurrence bug — two copies against one ledger copy both came
 * out Duplicate, the second "of" the first).
 */
fun buildPreview(
    result: ParseResult,
    fileName: String? = null,
    existing: List<ExistingTransaction> = emptyList(),
    config: DedupConfig = DedupConfig(),
    /** SHA-256 of the exact file bytes, when the caller hashed them. */
    fileHash: String? = null,
    parserVersion: String = INGEST_PARSER_VERSION,
    /**
     * File keys of COMMITTED imports (Chavanni import_files
     * sha256 + parser_version, status committed). A match makes
     * the preview [ImportPreview.alreadyImported] unless
     * [forceReparse] (preview.py:828-837).
     */
    committedFileKeys: Set<FileImportKey> = emptySet(),
    forceReparse: Boolean = false,
    /**
     * Cancelled legs remembered from committed folio-CAS imports
     * (common.py `_cancelled_counts`): a purchase a later
     * statement reversed stays suppressed when an earlier
     * statement that still shows it is imported again.
     */
    cancelledMemory: List<CancelledLegMemory> = emptyList(),
): ImportPreview {
    val normalizedFileHash = fileHash?.trim()?.lowercase()
        ?.ifEmpty { null }
    val alreadyImported = !forceReparse && normalizedFileHash != null &&
        committedFileKeys.any {
            it.fileHash.trim().lowercase() == normalizedFileHash &&
                it.parserVersion == parserVersion
        }
    // Chavanni preview.py:903-915 reserves exact duplicates over the
    // whole file first ("a duplicate may come after the rows that
    // clash with it"), then preview.py:1090-1095 assigns clash rows
    // globally via common.py:730-1189 _best_conflict_assignment:
    // one stored row explains at most one file row, maximising the
    // number matched, then preferring the better match, never
    // depending on file/database order. The old Homefolio loop was
    // greedy first-fit in file order, so an early row could steal
    // the only candidate of a later row and the later row imported
    // as New (double-count).
    val batchAsExisting = result.transactions.mapIndexed { index, tx ->
        ExistingTransaction(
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
            accountHash = tx.accountHash,
            panMasked = tx.panMasked,
            balance = tx.printedBalance(),
            fingerprint = tx.fingerprint(),
        )
    }
    val existingFingerprints = existing.map { it.effectiveFingerprint() }
    val rowFingerprints = result.transactions.map { it.fingerprint() }
    val rowLegacyFingerprints =
        result.transactions.map { it.legacyFingerprint() }

    // Effective PAN is a pure function of the row's account
    // identity; cache it per account instead of rescanning the
    // whole ledger for every candidate pair (that, plus a
    // legacy-fingerprint SHA per pair, made staging quadratic
    // in file x ledger and froze the UI on large statements).
    val incomingPanCache = mutableMapOf<List<String?>, String?>()
    fun incomingPanFor(tx: ParsedTransaction): String? {
        val key = listOf(
            tx.source.name, tx.panMasked, tx.accountMasked,
            tx.accountHash, tx.instrument.folioMasked,
            tx.rawFields["mfIdentityHash"],
        )
        return incomingPanCache.getOrPut(key) {
            effectiveIncomingPan(tx, result.panMasked, existing)
        }
    }
    val rowIncomingPans = result.transactions.map { incomingPanFor(it) }

    // Candidate indexing, semantics identical: dedupEdge can
    // only match on fingerprint equality, same-source external
    // id, Zerodha dedup-key instrument variants, or equal
    // instrument identity (near/cross-source/date-shift rules).
    // Indexing those keys prunes the file x ledger pair scan
    // to plausible pairs; dedupEdge still decides every pair.
    fun identityIndexKeys(ref: InstrumentRef): List<String> {
        val identity = ref.identityKey() ?: return emptyList()
        val keys = mutableListOf(identity)
        if (':' in identity) {
            keys += identity.substringAfter(':')
        } else {
            keys += "NSE:$identity"
            keys += "BSE:$identity"
            keys += "AMFI:$identity"
        }
        return keys
    }
    fun externalIndexKey(source: SourceKind, externalId: String?) =
        externalId?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { source.name + "|" + it.uppercase() }

    val existingByFingerprint = existing.indices
        .groupBy { existingFingerprints[it] }
    val existingByExternal = existing.indices
        .mapNotNull { poolIndex ->
            externalIndexKey(
                existing[poolIndex].source,
                existing[poolIndex].externalId,
            )?.let { it to poolIndex }
        }
        .groupBy({ it.first }, { it.second })
    val existingByIdentity = existing.indices
        .flatMap { poolIndex ->
            identityIndexKeys(existing[poolIndex].instrument)
                .map { it to poolIndex }
        }
        .groupBy({ it.first }, { it.second })

    fun candidatePoolIndexes(rowIndex: Int): List<Int> {
        val tx = result.transactions[rowIndex]
        val pool = sortedSetOf<Int>()
        pool += existingByFingerprint[rowFingerprints[rowIndex]].orEmpty()
        pool += existingByFingerprint[rowLegacyFingerprints[rowIndex]]
            .orEmpty()
        externalIndexKey(tx.source, tx.externalId)?.let { key ->
            pool += existingByExternal[key].orEmpty()
        }
        // Near rules need identity + date + type on the row;
        // the Zerodha dedup-key rule needs identity variants
        // (its key carries date/quantity/amount, checked in
        // dedupEdge). Index lookup is a superset of both.
        for (key in identityIndexKeys(tx.instrument)) {
            pool += existingByIdentity[key].orEmpty()
        }
        return pool.toList()
    }

    // Edges computed once per row; pass 1 takes the exact
    // subset, pass 2 the rest (previously both passes rescanned
    // every pair).
    val ledgerEdgesByRow: List<List<DedupEdge>> =
        result.transactions.indices.map { rowIndex ->
            val tx = result.transactions[rowIndex]
            candidatePoolIndexes(rowIndex).mapNotNull { poolIndex ->
                dedupEdge(
                    tx, rowIndex, existing[poolIndex], poolIndex,
                    config,
                    txFingerprint = rowFingerprints[rowIndex],
                    txLegacyFingerprint =
                        rowLegacyFingerprints[rowIndex],
                    candidateFingerprint =
                        existingFingerprints[poolIndex],
                    incomingPanMasked = rowIncomingPans[rowIndex],
                )
            }
        }

    val classificationByIndex = mutableMapOf<Int, Classification>()
    // Pass 1: exact duplicates against the ledger only (fingerprint /
    // identical external id), reserved over the whole file first.
    // Batch rows are NOT candidates here: occurrence counting is
    // file copies vs ledger copies (preview.py:943-949,
    // `occurrence_index < len(active_matches)`), so the second copy
    // against one ledger copy is the extra occurrence, never a
    // duplicate of the first copy.
    val exactEdges = ledgerEdgesByRow.flatten().filter { it.exact }
    val reservedPoolIndexes = mutableSetOf<Int>()
    for ((rowIndex, edge) in solveDedupAssignment(exactEdges)) {
        classificationByIndex[rowIndex] = edge.classification
        reservedPoolIndexes += edge.poolIndex
    }
    // Pass 1.5: cancelled-leg memory (Chavanni common.py:518-541
    // `_cancelled_counts` + preview.py:1596-1602: a copy duplicates
    // while its occurrence is below active copies + suppressed
    // copies). Exact duplicates above consumed the active copies;
    // the next copies of a reversed row are duplicates of the
    // cancellation, never resurrected as New and never offered as
    // conflicts. Folio-CAS sources only, exactly as
    // `_suppressed_count_for_dedup` gates on _FOLIO_CAS_SOURCES.
    if (result.source in FOLIO_CAS_SOURCES && cancelledMemory.isNotEmpty()) {
        val suppressed = suppressedCancelledLegs(cancelledMemory)
        for (rowIndex in result.transactions.indices) {
            if (rowIndex in classificationByIndex) continue
            val tx = result.transactions[rowIndex]
            val entry = suppressed.firstOrNull {
                it.remaining > 0 && cancelledLegMatchesTx(it.leg, tx)
            } ?: continue
            entry.remaining--
            classificationByIndex[rowIndex] = Classification.Duplicate(
                existingId = "cancelled:${entry.importId}",
                reason = "Reversed later, as another imported " +
                    "statement shows; importing it again would " +
                    "resurrect a cancelled transaction",
            )
        }
    }
    // Pass 2: near duplicates and conflicts for the remaining rows,
    // globally assigned against unreserved ledger rows only.
    // Chavanni preview.py:1075-1123: reserved_ids (the exact
    // duplicates above) are excluded from the clash pool entirely —
    // a conflict edge may not reuse a reserved row either. One
    // stored row explains at most one file row; a corrected copy
    // arriving in the same file as an exact copy is therefore the
    // extra occurrence (New, shown in review), not a second claim
    // on the row the exact copy already explained.
    val clashEdges = result.transactions.indices
        .filter { it !in classificationByIndex }
        .flatMap { rowIndex ->
            ledgerEdgesByRow[rowIndex].filter {
                !it.exact && it.poolIndex !in reservedPoolIndexes
            }
        }
    for ((rowIndex, edge) in solveDedupAssignment(clashEdges)) {
        classificationByIndex[rowIndex] = edge.classification
    }
    // Pass 3: batch-internal matches, in file order. A row still
    // unclassified is New and becomes a candidate for later rows;
    // a row classified Duplicate/Conflict against the ledger (or
    // against an earlier New row) never becomes one, because it
    // will not insert and so cannot explain a later copy. The
    // candidate is not consumed: every extra copy duplicates the
    // one New row that will insert (three copies, no ledger copy:
    // one New, two Duplicates of batch:0; three copies against one
    // ledger copy: one Duplicate of the ledger, one New, one
    // Duplicate of that New row).
    val newBatchIndexes = mutableListOf<Int>()
    // Same candidate indexing for batch-internal matches:
    // only earlier New rows sharing fingerprint / external id /
    // instrument identity can match (see candidatePoolIndexes).
    val batchByFingerprint = mutableMapOf<String, MutableList<Int>>()
    val batchByExternal = mutableMapOf<String, MutableList<Int>>()
    val batchByIdentity = mutableMapOf<String, MutableList<Int>>()
    fun indexNewBatchRow(batchIndex: Int) {
        val batchTx = result.transactions[batchIndex]
        batchByFingerprint.getOrPut(rowFingerprints[batchIndex]) {
            mutableListOf()
        } += batchIndex
        externalIndexKey(batchTx.source, batchTx.externalId)?.let { key ->
            batchByExternal.getOrPut(key) { mutableListOf() } += batchIndex
        }
        for (key in identityIndexKeys(batchTx.instrument)) {
            batchByIdentity.getOrPut(key) { mutableListOf() } += batchIndex
        }
    }
    fun markNewBatchRow(batchIndex: Int) {
        newBatchIndexes += batchIndex
        indexNewBatchRow(batchIndex)
    }
    for (rowIndex in result.transactions.indices) {
        if (rowIndex in classificationByIndex) continue
        val tx = result.transactions[rowIndex]
        // Zerodha identical twins are occurrence copies, not batch
        // duplicates (zerodha.py:839-861 occurrence_index;
        // preview.py:1596-1602 occurrence < ledger count): two
        // identical trades in one tradebook both import, and
        // against one ledger copy exactly one is the duplicate
        // (passes 1-2 assign one-to-one). Intra-file trade-id
        // repeats were already dropped by the parser.
        if (tx.source == SourceKind.ZERODHA_TRADEBOOK) {
            markNewBatchRow(rowIndex)
            continue
        }
        val batchCandidates = sortedSetOf<Int>()
        batchCandidates +=
            batchByFingerprint[rowFingerprints[rowIndex]].orEmpty()
        batchCandidates +=
            batchByFingerprint[rowLegacyFingerprints[rowIndex]].orEmpty()
        externalIndexKey(tx.source, tx.externalId)?.let { key ->
            batchCandidates += batchByExternal[key].orEmpty()
        }
        for (key in identityIndexKeys(tx.instrument)) {
            batchCandidates += batchByIdentity[key].orEmpty()
        }
        val best = batchCandidates.mapNotNull { batchIndex ->
            dedupEdge(
                tx, rowIndex, batchAsExisting[batchIndex], batchIndex,
                config,
                txFingerprint = rowFingerprints[rowIndex],
                txLegacyFingerprint = rowLegacyFingerprints[rowIndex],
                candidateFingerprint = rowFingerprints[batchIndex],
                incomingPanMasked = rowIncomingPans[rowIndex],
            )
        }.minWithOrNull(
            compareBy({ it.cost }, { it.candidateKey }, { it.poolIndex }),
        )
        if (best != null) {
            classificationByIndex[rowIndex] = best.classification
        } else {
            markNewBatchRow(rowIndex)
        }
    }

    val classified = result.transactions.mapIndexed { index, tx ->
        ClassifiedTransaction(
            index, tx, classificationByIndex[index] ?: Classification.New,
        )
    }.toMutableList()

    applySettlementClassification(classified, existing, batchAsExisting)

    if (alreadyImported) {
        // Chavanni preview of a committed file: every row it
        // inserted is held (duplicates), settled depository rows
        // are stored copies too, and cancelled removals are not
        // re-derived (preview.py:1903 cancelled_rows = []).
        // Conflicts stay conflicts — the clash is still the
        // user's question, answered only by a forced re-parse.
        for (i in classified.indices) {
            val row = classified[i]
            if (row.classification is Classification.New ||
                row.classification is Classification.Settled
            ) {
                classified[i] = row.copy(
                    classification = Classification.Duplicate(
                        existingId = "file:$normalizedFileHash",
                        reason = "This exact file was already " +
                            "imported; committing it again adds nothing",
                    ),
                )
            }
        }
    }

    val cancelledMatches = if (alreadyImported) {
        emptyList()
    } else {
        matchCancelledLegs(result, classified, existing)
    }
    // PRIMARY -> identified (or the reverse): name the account
    // change at preview level, not just per-row, so the user
    // knows why matching trades are questions.
    val accountChangeWarnings = classified.mapNotNull { row ->
        val conflict = row.classification as? Classification.Conflict
            ?: return@mapNotNull null
        if ("account changed" !in conflict.reason) return@mapNotNull null
        val candidate = existing.firstOrNull { it.id == conflict.existingId }
        listOfNotNull(
            row.transaction.accountMasked, candidate?.accountMasked,
        )
    }.flatten().distinct().takeIf { it.isNotEmpty() }?.let { accounts ->
        listOf(
            "Account identity changed between imports " +
                "(${accounts.joinToString(" vs ")}): one file named no " +
                "Zerodha client id (ZERODHA-PRIMARY) and the other " +
                "named the account. Matching trades are shown as " +
                "duplicate-or-conflict questions below, not imported " +
                "twice silently - confirm in review whether " +
                "ZERODHA-PRIMARY was this same account.",
        )
    } ?: emptyList()
    val warnings = result.warnings.map {
            maskFoliosInText(maskPansInText(it))
        } + accountChangeWarnings +
        cancelledMatches.map { match ->
            "This statement cancels a transaction already in your " +
                "ledger (${match.leg.eventType} " +
                "${match.leg.quantity.stripTrailingZeros().toPlainString()} " +
                "units on ${match.leg.tradeDate}); committing will " +
                "remove the stored copy. Undoing the import " +
                "restores it."
        }

    return ImportPreview(
        source = result.source,
        fileName = sanitizedImportFileName(fileName),
        transactions = classified,
        holdings = dedupeHoldings(result.holdings.map(::finishHolding)),
        panMasked = result.panMasked
            ?: result.transactions.firstNotNullOfOrNull { it.panMasked },
        periodStart = result.periodStart,
        periodEnd = result.periodEnd,
        warnings = warnings,
        skippedRows = result.skippedRows,
        cancelled = result.cancelled,
        cancelledMatches = cancelledMatches,
        fileHash = normalizedFileHash,
        parserVersion = parserVersion,
        alreadyImported = alreadyImported,
    )
}

/** CAMS/KFintech/MFCentral print the same registrar records
 *  (Chavanni common.py `_FOLIO_CAS_SOURCES`). */
private val FOLIO_CAS_SOURCES = setOf(
    SourceKind.CAMS_CAS, SourceKind.KFINTECH_CAS,
    SourceKind.MFCENTRAL_CAS,
)

/** Raw casparser type -> Homefolio type (cas_pdf.py TXN_MAP). */
private fun cancelledTxType(eventType: String): TxType? =
    when (eventType.trim().uppercase()) {
        "PURCHASE", "PURCHASE_SIP" -> TxType.PURCHASE
        "DIVIDEND_REINVEST" -> TxType.DIVIDEND_REINVEST
        "REDEMPTION" -> TxType.REDEMPTION
        "SWITCH_IN", "SWITCH_IN_MERGER" -> TxType.SWITCH_IN
        "SWITCH_OUT" -> TxType.SWITCH_OUT
        "SWITCH_OUT_MERGER", "GIFT_OUT", "TRANSMISSION_OUT" ->
            TxType.TRANSFER_OUT
        "GIFT_IN", "TRANSMISSION_IN" -> TxType.TRANSFER_IN
        "DIVIDEND_PAYOUT" -> TxType.DIVIDEND
        // TXN_MAP BONUS -> BUY, stored/read back as a nil-cost
        // purchase; SEGREGATION stays its own oracle type and
        // is stored as a transfer-in (see cancelledStoredTypes).
        "BONUS" -> TxType.PURCHASE
        "SEGREGATION" -> TxType.CORPORATE_ACTION
        else -> TxType.entries.firstOrNull {
            it.name == eventType.trim().uppercase()
        }
    }

/**
 * Exact cancelled-leg category (Chavanni dedup-key event_type):
 * a purchase is not a switch-in and a redemption is not a
 * switch-out, so identical twins of different kinds never
 * explain each other. SIP folds into purchase; a reinvestment
 * keeps its own category, the form Chavanni's TXN_MAP emits
 * for it (cas_pdf.py:60 DIVIDEND_REINVEST -> DIVIDEND_REINVEST).
 */
private fun cancelledLegCategory(eventType: String): String? =
    when (val raw = eventType.trim().uppercase()) {
        // Oracle TXN_MAP vocabulary (cas_pdf.py:56-73): a
        // cancelled purchase/SIP/bonus is a BUY leg and a
        // cancelled redemption a SELL leg; a cancelled
        // reinvestment stays DIVIDEND_REINVEST. Stored Homefolio
        // rows read back as PURCHASE/REDEMPTION, so BUY/SELL
        // must fold into those categories or a real leg never
        // matches its stored copy. A zero-amount BUY (bonus)
        // still cannot match a priced purchase: amountMatches
        // requires a zero/absent stored amount for such legs.
        // Raw casparser types fold through TXN_MAP exactly as
        // the oracle dedup key does (cas_pdf.py:56-73): an
        // incoming BONUS row is a BUY/PURCHASE leg, a gift or
        // transmission in is TRANSFER_IN, and a gift /
        // transmission / merger out is TRANSFER_OUT. Keeping
        // the raw names distinct made a remembered BUY leg
        // never suppress a re-imported bonus (and a genuine
        // emitted bonus never explain a cancelled BUY twin).
        // DIVIDEND_REINVEST stays distinct: TXN_MAP keeps it,
        // and the stored marker now does too.
        "BUY", "PURCHASE", "PURCHASE_SIP", "BONUS" -> "PURCHASE"
        "DIVIDEND_REINVEST" -> "DIVIDEND_REINVEST"
        "SELL", "REDEMPTION" -> "REDEMPTION"
        "DIVIDEND", "DIVIDEND_PAYOUT" -> "DIVIDEND_PAYOUT"
        "GIFT_IN", "TRANSMISSION_IN", "TRANSFER_IN" ->
            "TRANSFER_IN"
        "GIFT_OUT", "TRANSMISSION_OUT", "SWITCH_OUT_MERGER",
        "TRANSFER_OUT" -> "TRANSFER_OUT"
        "SWITCH_IN", "SWITCH_OUT",
        "SEGREGATION", "SWITCH_IN_MERGER" -> raw
        else -> cancelledTxType(raw)?.name
    }

/**
 * Stored ledger forms a leg category may match. Exact by
 * default; the exceptions are the legs whose stored form
 * differs from their printed type: BONUS is stored as a
 * nil-cost Buy (PURCHASE/BUY read-back), SEGREGATION as a
 * TransferIn, and SWITCH_IN_MERGER as a Buy or TransferIn
 * depending on the importing path. A plain SWITCH_IN leg
 * matches only a stored switch-in, never a purchase.
 */
private fun cancelledStoredTypes(category: String): Set<TxType> =
    when (category) {
        // CORPORATE_ACTION is the legacy stored form of a bonus
        // credit; the amount gate (zero leg vs priced purchase)
        // keeps a cancelled priced purchase from matching it.
        "PURCHASE" -> setOf(
            TxType.PURCHASE, TxType.BUY, TxType.CORPORATE_ACTION,
        )
        // A reinvestment imported before the marker exists is a
        // stored PURCHASE/BUY, indistinguishable from a purchase;
        // a cancelled reinvest leg must still match that copy.
        "DIVIDEND_REINVEST" -> setOf(
            TxType.DIVIDEND_REINVEST, TxType.PURCHASE, TxType.BUY,
        )
        "REDEMPTION" -> setOf(TxType.REDEMPTION, TxType.SELL)
        "SWITCH_IN" -> setOf(TxType.SWITCH_IN)
        "SWITCH_OUT" -> setOf(TxType.SWITCH_OUT)
        "SEGREGATION" -> setOf(
            TxType.TRANSFER_IN, TxType.CORPORATE_ACTION,
        )
        "SWITCH_IN_MERGER" -> setOf(
            TxType.BUY, TxType.PURCHASE, TxType.SWITCH_IN,
            TxType.TRANSFER_IN,
        )
        "TRANSFER_OUT" -> setOf(TxType.TRANSFER_OUT)
        "TRANSFER_IN" -> setOf(TxType.TRANSFER_IN)
        "DIVIDEND_PAYOUT" -> setOf(TxType.DIVIDEND)
        else -> cancelledTxType(category)?.let { setOf(it) }
            ?: emptySet()
    }

/** Hash agreement: full hash vs stored 8-char label suffix. */
private fun identityHashesAgree(a: String?, b: String?): Boolean {
    val x = a?.trim()?.lowercase()?.ifEmpty { null } ?: return false
    val y = b?.trim()?.lowercase()?.ifEmpty { null } ?: return false
    return x.startsWith(y) || y.startsWith(x)
}

private fun cancelledAccountKey(folio: String?, account: String?): String? =
    canonicalMaskedRefKey(folio) ?: canonicalMaskedRefKey(account)

private fun cancelledInstrumentVariants(ref: InstrumentRef): Set<String> =
    listOfNotNull(
        ref.isin?.trim()?.uppercase()?.ifEmpty { null },
        ref.name?.trim()?.uppercase()?.ifEmpty { null },
        ref.name?.let(::canonicalCancelledInstrumentKey),
        ref.identityKey()?.uppercase(),
    ).toSet()

/**
 * Canonical cancelled-leg instrument key: an ISIN stays an
 * ISIN; a scheme name keys on its alphanumeric words, so
 * punctuation/spacing variants of one name are one key.
 * ISIN-vs-name is reconciled in [suppressedCancelledLegs],
 * where the two representations of one leg must collapse to
 * one suppressed count, not two.
 */
private fun canonicalCancelledInstrumentKey(raw: String): String {
    val upper = raw.trim().uppercase()
    if (Regex("[A-Z]{2}[A-Z0-9]{9}[0-9]").matches(upper)) {
        return upper
    }
    return upper.replace(Regex("[^A-Z0-9]+"), " ").trim()
}

private fun isIsinShaped(key: String): Boolean =
    Regex("[A-Z]{2}[A-Z0-9]{9}[0-9]").matches(key)

/**
 * Canonical cancelled-leg account key across representations:
 * the folio mask when present (bullet/X forms already fold in
 * [canonicalMaskedRefKey]), else the identity hash truncated
 * to the 8-char label suffix stored rows carry, so a full
 * hash and its suffix are one key. A hash-only leg and a
 * mask-only leg of the same account are reconciled in
 * [suppressedCancelledLegs].
 */
private fun canonicalCancelledAccountKey(leg: CancelledLeg): String? =
    cancelledAccountKey(leg.folioMasked, null)
        ?: leg.mfIdentityHash?.trim()?.lowercase()
            ?.ifEmpty { null }?.let { "hash:${it.take(8)}" }

private fun cancelledAmountMatches(
    leg: CancelledLeg,
    amount: BigDecimal?,
): Boolean =
    if (leg.amount.signum() != 0) {
        amount != null &&
            amount.abs().compareTo(leg.amount.abs()) == 0
    } else {
        // Zero-amount leg (bonus): the other side's amount must
        // be absent or zero, never a priced purchase.
        amount == null || amount.signum() == 0
    }

private fun cancelledScopeMatches(
    leg: CancelledLeg,
    folio: String?,
    account: String?,
    mfHash: String?,
    holderHash: String?,
    panMasked: String?,
): Boolean {
    if (leg.mfIdentityHash != null) {
        if (!identityHashesAgree(leg.mfIdentityHash, mfHash)) {
            return false
        }
    } else if (cancelledAccountKey(folio, account) !=
        cancelledAccountKey(leg.folioMasked, null)
    ) {
        return false
    }
    if (leg.holderIdentityHash != null && holderHash != null &&
        !identityHashesAgree(leg.holderIdentityHash, holderHash)
    ) {
        return false
    }
    return !maskedPansDiffer(leg.panMasked, panMasked)
}

/** Exact cancelled-leg category of an incoming statement row. */
private fun txCancelledCategory(tx: ParsedTransaction): String? =
    tx.rawFields["mfRawType"]?.let(::cancelledLegCategory)
        ?: tx.type?.let { cancelledLegCategory(it.name) }

/**
 * Dedup-key equality between a remembered cancelled leg and an
 * incoming row (common.py `_cancelled_counts` is keyed by the
 * oracle dedup key within one account): exact category,
 * instrument, date, quantity and gross amount, account-scoped.
 */
private fun cancelledLegMatchesTx(
    leg: CancelledLeg,
    tx: ParsedTransaction,
): Boolean {
    val category = cancelledLegCategory(leg.eventType) ?: return false
    if (txCancelledCategory(tx) != category) return false
    if (leg.tradeDate == null || tx.tradeDate != leg.tradeDate) {
        return false
    }
    if (leg.quantity.signum() <= 0 || tx.quantity == null ||
        tx.quantity.abs().compareTo(leg.quantity.abs()) != 0
    ) {
        return false
    }
    if (!cancelledAmountMatches(leg, tx.amount)) return false
    if (canonicalCancelledInstrumentKey(leg.instrumentKey) !in
        cancelledInstrumentVariants(tx.instrument)
    ) {
        return false
    }
    return cancelledScopeMatches(
        leg,
        tx.instrument.folioMasked,
        tx.accountMasked,
        tx.rawFields["mfIdentityHash"],
        tx.rawFields["holderIdentityHash"],
        tx.panMasked,
    )
}

private class SuppressedCancelledLeg(
    val importId: String,
    val leg: CancelledLeg,
    var remaining: Int,
)

/**
 * Remembered cancelled legs collapsed to suppressed counts:
 * for one dedup key in one account, the most copies in any one
 * committed statement, never the sum (common.py:524-526).
 *
 * The max is taken over a canonical key, not the raw
 * representation: the same leg remembered by two statements
 * may carry a full identity hash in one and only the folio
 * mask in the other, or an ISIN in one and the scheme name in
 * the other. Keying on the raw form gave each representation
 * its own suppressed count, so one cancelled copy suppressed
 * two incoming copies and a genuine twin was dropped as a
 * duplicate. Representation-compatible groups therefore
 * merge at the max count. Where compatibility is only
 * possible, not proven (hash-only vs mask-only, ISIN vs
 * name), merging can under-suppress — a resurfaced row stays
 * visible as New in review — which is the safe direction;
 * over-suppression silently drops a genuine row.
 */
private fun suppressedCancelledLegs(
    memory: List<CancelledLegMemory>,
): List<SuppressedCancelledLeg> {
    data class Key(
        val category: String,
        val instrument: String,
        val date: java.time.LocalDate,
        val quantity: String,
        val amount: String,
        val account: String,
    )
    fun keyOf(leg: CancelledLeg): Key? {
        val category = cancelledLegCategory(leg.eventType)
            ?: return null
        val date = leg.tradeDate ?: return null
        if (leg.quantity.signum() <= 0) return null
        val account = canonicalCancelledAccountKey(leg)
            ?: return null
        return Key(
            category = category,
            instrument = canonicalCancelledInstrumentKey(
                leg.instrumentKey,
            ),
            date = date,
            quantity = leg.quantity.abs().stripTrailingZeros()
                .toPlainString(),
            amount = leg.amount.abs().stripTrailingZeros()
                .toPlainString(),
            account = account,
        )
    }
    val best = linkedMapOf<Key, SuppressedCancelledLeg>()
    for (entry in memory) {
        val counts = linkedMapOf<Key, Pair<CancelledLeg, Int>>()
        for (leg in entry.legs) {
            val key = keyOf(leg) ?: continue
            val prior = counts[key]
            counts[key] = leg to ((prior?.second ?: 0) + 1)
        }
        for ((key, legAndCount) in counts) {
            val (leg, count) = legAndCount
            val prior = best[key]
            if (prior == null || count > prior.remaining) {
                best[key] = SuppressedCancelledLeg(
                    entry.importId, leg, count,
                )
            }
        }
    }
    // Merge representation-compatible groups at the max.
    fun compatible(a: Key, b: Key): Boolean {
        if (a.category != b.category || a.date != b.date ||
            a.quantity != b.quantity || a.amount != b.amount
        ) {
            return false
        }
        val accountOk = a.account == b.account ||
            a.account.startsWith("hash:") !=
                b.account.startsWith("hash:")
        val instrumentOk = a.instrument == b.instrument ||
            isIsinShaped(a.instrument) !=
                isIsinShaped(b.instrument)
        return accountOk && instrumentOk
    }
    fun specificity(leg: CancelledLeg): Int =
        (if (leg.mfIdentityHash != null) 2 else 0) +
            (if (isIsinShaped(
                    canonicalCancelledInstrumentKey(leg.instrumentKey),
                )
            ) 1 else 0)
    val merged = mutableListOf<Pair<Key, SuppressedCancelledLeg>>()
    for ((key, entry) in best) {
        val index = merged.indexOfFirst { (otherKey, _) ->
            compatible(key, otherKey)
        }
        if (index < 0) {
            merged += key to entry
        } else {
            val (otherKey, other) = merged[index]
            val winner = when {
                entry.remaining != other.remaining ->
                    if (entry.remaining > other.remaining) {
                        entry
                    } else {
                        other
                    }
                specificity(entry.leg) > specificity(other.leg) ->
                    entry
                else -> other
            }
            merged[index] = otherKey to SuppressedCancelledLeg(
                winner.importId,
                winner.leg,
                maxOf(entry.remaining, other.remaining),
            )
        }
    }
    return merged.map { it.second }
}

/**
 * Preview indexes that cancelled-leg memory committed since
 * the preview would suppress: the commit-time staleness check
 * (a statement reversing this row committed between preview
 * and commit must not let the row resurrect). Rows already
 * classified Duplicate by cancelled memory consume the
 * suppressed count first, exactly as preview pass 1.5 did;
 * only rows in [insertIndexes] can go stale.
 */
fun staleCancelledMemoryRows(
    preview: ImportPreview,
    memory: List<CancelledLegMemory>,
    insertIndexes: Set<Int>,
): List<Int> {
    if (preview.source !in FOLIO_CAS_SOURCES ||
        memory.isEmpty()
    ) {
        return emptyList()
    }
    val suppressed = suppressedCancelledLegs(memory)
    val stale = mutableListOf<Int>()
    for (row in preview.transactions) {
        val tx = row.transaction
        val entry = suppressed.firstOrNull {
            it.remaining > 0 && cancelledLegMatchesTx(it.leg, tx)
        } ?: continue
        val alreadySuppressed =
            (row.classification as? Classification.Duplicate)
                ?.existingId?.startsWith("cancelled:") == true
        if (alreadySuppressed) {
            entry.remaining--
        } else if (row.index in insertIndexes) {
            entry.remaining--
            stale += row.index
        }
    }
    return stale
}

/**
 * Match statement-cancelled legs to stored ledger rows
 * (Chavanni pipeline/preview.py cancelled matching): a leg
 * matches a stored row on dedup-key facts — exact type
 * category, instrument, date, quantity, gross amount —
 * scoped to the same account identity hash (carried on
 * stored rows from the account label) and holder. When the
 * leg carries an identity hash, a stored row without an
 * agreeing hash never matches on mask alone: two folios can
 * share a mask under different AMCs. Amount equality is
 * required whenever the leg amount is non-zero; a stored
 * row with unknown amount does not match such a leg.
 * Occurrence-aware: removals are only the stored copies in
 * excess of the copies this statement itself emits, so
 * identical twins (one cancelled, one genuine) keep the
 * genuine copy. One stored row is removed at most once.
 */
private fun matchCancelledLegs(
    result: ParseResult,
    classified: List<ClassifiedTransaction>,
    existing: List<ExistingTransaction>,
): List<CancelledMatch> {
    if (result.cancelled.isEmpty() || existing.isEmpty()) {
        return emptyList()
    }
    fun accountKey(folio: String?, account: String?): String? =
        cancelledAccountKey(folio, account)
    fun instrumentVariants(ref: InstrumentRef): Set<String> =
        cancelledInstrumentVariants(ref)
    fun grossAmount(
        candidate: ExistingTransaction,
        category: String,
    ): BigDecimal? {
        val amount = candidate.amount ?: return null
        val charges = candidate.charges ?: return amount
        return when (category) {
            "PURCHASE", "DIVIDEND_REINVEST", "SWITCH_IN",
            "SWITCH_IN_MERGER" -> amount - charges
            "REDEMPTION", "SWITCH_OUT" -> amount + charges
            else -> amount
        }
    }
    fun amountMatches(leg: CancelledLeg, amount: BigDecimal?): Boolean =
        cancelledAmountMatches(leg, amount)
    fun scopeMatches(
        leg: CancelledLeg,
        folio: String?,
        account: String?,
        mfHash: String?,
        holderHash: String?,
        panMasked: String?,
    ): Boolean = cancelledScopeMatches(
        leg, folio, account, mfHash, holderHash, panMasked,
    )

    data class LegGroup(
        val category: String,
        val instrument: String,
        val date: java.time.LocalDate,
        val quantity: String,
        val amount: String,
        val account: String,
    )
    val legsByGroup = linkedMapOf<LegGroup, MutableList<CancelledLeg>>()
    for (leg in result.cancelled) {
        val category = cancelledLegCategory(leg.eventType) ?: continue
        val date = leg.tradeDate ?: continue
        // Canonical group key: mask + hash suffix when both
        // are carried (two AMCs can share a mask), else
        // whichever representation the leg has; instrument
        // name punctuation folds. Quantity is a magnitude.
        val mask = accountKey(leg.folioMasked, null)
        val hash = leg.mfIdentityHash?.trim()?.lowercase()
            ?.ifEmpty { null }?.take(8)
        val account = when {
            mask != null && hash != null -> "$mask|hash:$hash"
            mask != null -> mask
            hash != null -> "hash:$hash"
            else -> continue
        }
        if (leg.quantity.signum() <= 0) continue
        val key = LegGroup(
            category = category,
            instrument = canonicalCancelledInstrumentKey(
                leg.instrumentKey,
            ),
            date = date,
            quantity = leg.quantity.abs()
                .stripTrailingZeros().toPlainString(),
            amount = leg.amount.abs().stripTrailingZeros().toPlainString(),
            account = account,
        )
        legsByGroup.getOrPut(key) { mutableListOf() } += leg
    }

    val matches = mutableListOf<CancelledMatch>()
    val claimedIds = mutableSetOf<String>()
    for ((key, legs) in legsByGroup) {
        val leg = legs.first()
        val storedTypes = cancelledStoredTypes(key.category)
        val stored = existing.filter { candidate ->
            candidate.id !in claimedIds &&
                candidate.type in storedTypes &&
                candidate.tradeDate == key.date &&
                candidate.quantity != null &&
                candidate.quantity.abs()
                    .stripTrailingZeros().toPlainString() == key.quantity &&
                amountMatches(leg, grossAmount(candidate, key.category)) &&
                key.instrument in instrumentVariants(candidate.instrument) &&
                scopeMatches(
                    leg,
                    candidate.instrument.folioMasked,
                    candidate.accountMasked,
                    candidate.mfIdentityHash,
                    candidate.holderIdentityHash,
                    candidate.panMasked,
                )
        }.sortedBy { it.id }
        if (stored.isEmpty()) continue
        // Copies this statement emits are genuine; only stored
        // copies beyond them can be the cancelled ones. Emitted
        // rows match by exact raw category when known, so an
        // emitted switch-in never explains a cancelled purchase.
        val emitted = classified.count { row ->
            val tx = row.transaction
            val rawCategory = tx.rawFields["mfRawType"]
                ?.let(::cancelledLegCategory)
            val typeMatches = if (rawCategory != null) {
                rawCategory == key.category
            } else {
                tx.type in storedTypes
            }
            typeMatches &&
                tx.tradeDate == key.date &&
                tx.quantity != null &&
                tx.quantity.abs()
                    .stripTrailingZeros().toPlainString() == key.quantity &&
                amountMatches(leg, tx.amount) &&
                key.instrument in instrumentVariants(tx.instrument) &&
                scopeMatches(
                    leg,
                    tx.instrument.folioMasked,
                    tx.accountMasked,
                    tx.rawFields["mfIdentityHash"],
                    tx.rawFields["holderIdentityHash"],
                    tx.panMasked,
                )
        }
        val removals = minOf(
            legs.size,
            maxOf(0, stored.size - emitted),
        )
        for (i in 0 until removals) {
            val candidate = stored[i]
            claimedIds += candidate.id
            matches += CancelledMatch(
                leg = legs[i],
                existingId = candidate.id,
                reason = "Statement cancels this stored transaction; " +
                    "it never settled",
            )
        }
    }
    return matches
}

/**
 * File name safe to persist on the import batch. [sanitizeFileName]
 * masks a PAN in the name to the X-mask form (`XXXXX1234F`), but
 * that form is itself PAN-shaped (`[A-Z]{5}[0-9]{4}[A-Z]`), so the
 * ImportEntity guard (`file_name_sanitised must not contain a PAN`)
 * trips on it and the whole commit dies. Rewrite any PAN-shaped
 * token to the bullet display form (`••••••1234`, as
 * displayMaskedPan produces for panMasked) before it can be stored.
 */
fun sanitizedImportFileName(raw: String?): String? =
    sanitizeFileName(raw)?.replace(PAN_SHAPED_TOKEN) { match ->
        "••••••" + match.groupValues[1]
    }

private val PAN_SHAPED_TOKEN =
    Regex("""(?i)(?<![A-Z0-9])[A-Z]{5}([0-9]{4})[A-Z](?![A-Z0-9])""")

/**
 * Settlement pass (Chavanni depository rule): a New depository
 * credit/debit that delivers broker trades already known is
 * reclassified [Classification.Settled] so it is not imported on
 * top of the tradebook. Stored depository rows consume settlement
 * capacity first, so a later file cannot steal a stored row's
 * match. Off-market/unclear narrations never settle.
 */
private fun applySettlementClassification(
    classified: MutableList<ClassifiedTransaction>,
    existing: List<ExistingTransaction>,
    batchAsExisting: List<ExistingTransaction>,
) {
    fun isDepository(tx: ParsedTransaction): Boolean =
        tx.source in setOf(SourceKind.CDSL_CAS, SourceKind.NSDL_CAS) &&
            tx.type in setOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT) &&
            tx.tradeDate != null && (tx.quantity?.signum() ?: 0) > 0 &&
            tx.instrument.identityKey() != null

    val incoming = classified.filter {
        it.classification is Classification.New && isDepository(it.transaction)
    }
    if (incoming.isEmpty()) return

    val batchNewIndexes = classified
        .filter { it.classification is Classification.New }
        .map { it.index }.toSet()
    val tradeCandidates = existing.filter {
        it.type in setOf(TxType.BUY, TxType.SELL) &&
            it.source !in setOf(SourceKind.CDSL_CAS, SourceKind.NSDL_CAS)
    } + batchAsExisting.filter {
        it.id.removePrefix("batch:").toIntOrNull() in batchNewIndexes &&
            it.type in setOf(TxType.BUY, TxType.SELL) &&
            it.source !in setOf(SourceKind.CDSL_CAS, SourceKind.NSDL_CAS)
    }
    if (tradeCandidates.isEmpty()) return

    // Group by instrument AND holder: settlement is per PAN in
    // Chavanni, so two holders' rows for one ISIN must not share
    // broker-trade capacity. Rows with no holder evidence group
    // together (differentHolder still guards each candidate).
    fun holderKey(tx: ParsedTransaction): String = listOf(
        canonicalMaskedPanKey(tx.panMasked),
        canonicalMaskedRefKey(tx.accountMasked),
        canonicalMaskedRefKey(tx.instrument.folioMasked),
    ).joinToString("|") { it.orEmpty() }
    for ((groupKey, group) in incoming.groupBy {
        it.transaction.instrument.identityKey() to holderKey(it.transaction)
    }) {
        val identity = groupKey.first
        val firstTx = group.first().transaction
        val trades = tradeCandidates.filter { candidate ->
            candidate.instrument.identityKey() == identity &&
                candidate.tradeDate != null &&
                (candidate.quantity?.signum() ?: 0) > 0 &&
                !differentHolder(firstTx, candidate)
        }.map { candidate ->
            BrokerTrade(
                ref = candidate.id,
                tradeDate = candidate.tradeDate!!,
                quantity = candidate.quantity!!.abs(),
                side = if (candidate.type == TxType.BUY) {
                    BrokerSide.BUY
                } else {
                    BrokerSide.SELL
                },
            )
        }
        if (trades.isEmpty()) continue
        // Stored depository rows settle first (negative keys/order).
        // Only stored DEPOSITORY rows consume capacity: a stored gift
        // or own-account transfer is not a settlement delivery and
        // must not steal a broker trade's match.
        val storedRows = existing.filter { candidate ->
            candidate.source in setOf(
                    SourceKind.CDSL_CAS, SourceKind.NSDL_CAS, SourceKind.UNKNOWN,
                ) &&
                candidate.type in setOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT) &&
                candidate.instrument.identityKey() == identity &&
                candidate.tradeDate != null &&
                (candidate.quantity?.signum() ?: 0) > 0 &&
                !differentHolder(firstTx, candidate)
        }.mapIndexed { i, candidate ->
            DepositoryRow(
                key = -(i + 1),
                tradeDate = candidate.tradeDate!!,
                quantity = candidate.quantity!!.abs(),
                side = if (candidate.type == TxType.TRANSFER_IN) {
                    SettlementSide.IN
                } else {
                    SettlementSide.OUT
                },
                // Already in the ledger as a depository row: it
                // consumed capacity when imported, narration or not.
                kind = DepositoryNarrationKind.MARKET,
                order = -1000 + i,
            )
        }
        val incomingRows = group.map { row ->
            val tx = row.transaction
            val narration = depositoryNarrationOf(
                tx.rawType,
                tx.notes ?: tx.rawFields.entries.firstOrNull { (key, _) ->
                    key.lowercase().contains("narration") ||
                        key.lowercase().contains("description") ||
                        key.lowercase().contains("particular")
                }?.value,
            )
            DepositoryRow(
                key = row.index,
                tradeDate = tx.tradeDate!!,
                quantity = tx.quantity!!.abs(),
                side = if (tx.type == TxType.TRANSFER_IN) {
                    SettlementSide.IN
                } else {
                    SettlementSide.OUT
                },
                kind = classifyDepositoryNarration(narration),
                order = row.index,
            )
        }
        val matches = matchSettlements(storedRows + incomingRows, trades)
            .filter { it.row.key >= 0 && it.settled.signum() > 0 }
        for (match in matches) {
            val position = classified.indexOfFirst { it.index == match.row.key }
            if (position < 0) continue
            val allocationText = match.allocations.joinToString {
                "${it.quantity.stripTrailingZeros().toPlainString()} " +
                    "from ${it.side.name.lowercase()} on ${it.tradeDate}"
            }
            val reason = if (match.remainder.signum() == 0) {
                "Settles broker trade(s) already in the ledger " +
                    "($allocationText); importing it would double-count"
            } else {
                "Partly settles broker trade(s) ($allocationText); " +
                    "${match.remainder.stripTrailingZeros().toPlainString()} " +
                    "unit(s) are not explained by a broker trade - " +
                    "needs your answer in review"
            }
            classified[position] = classified[position].copy(
                classification = Classification.Settled(
                    settledQuantity = match.settled,
                    remainderQuantity = match.remainder,
                    allocations = match.allocations,
                    reason = reason,
                ),
            )
        }
    }
}

/**
 * Canonical masked-reference key: bullet/star masks read as X, case
 * and separators are cosmetic, label prefixes are dropped. Mask
 * LENGTH is kept for folio/account refs ("XXX5678" vs "XXXXX5678"
 * encode different original lengths and stay different, erring
 * toward keeping both rows for review) — but the mask glyph itself
 * must not matter: "••••4821" and "XXXX4821" are the same folio.
 * The old normalisation stripped bullets entirely, so a bullet
 * mask never equalled its X-mask twin and cross-source dedup /
 * settlement grouping silently split one holder into two.
 */
private val MASK_GLYPHS = Regex("""[•·*]""")
private val NON_ALNUM = Regex("""[^A-Z0-9]""")

internal fun canonicalMaskedRefKey(value: String?): String? {
    if (value.isNullOrBlank()) return null
    var key = value.uppercase()
        .replace(MASK_GLYPHS, "X")
        .replace(NON_ALNUM, "")
    for (label in listOf(
        "FOLIONO", "FOLIO", "ACCOUNTNO", "ACCOUNT",
        "CLIENTID", "CLIENT", "BOID", "DPID", "PAN",
    )) {
        if (key.startsWith(label) && key.length > label.length) {
            key = key.removePrefix(label)
            break
        }
    }
    return key.ifEmpty { null }
}

/**
 * Canonical masked-PAN key. The same PAN arrives as `XXXXX1234F`
 * (parser mask), `••••••1234` (app display mask, final letter
 * dropped) and `ABC****F`-style variants; comparing those verbatim
 * made one holder look like two and blocked dedup/settlement
 * across sources. Key on the visible digits plus the final letter
 * when present: `1234F` vs `1234K` still differ (different
 * holders), `1234F` vs `1234` do not (the letter is simply not
 * shown on one side).
 */
internal fun canonicalMaskedPanKey(value: String?): String? {
    val key = canonicalMaskedRefKey(value) ?: return null
    val digits = key.filter { it.isDigit() }
    if (digits.length < 4) return key
    val suffix = digits.takeLast(4)
    val finalLetter = key.lastOrNull()?.takeIf { it.isLetter() && it != 'X' }
    return suffix + (finalLetter?.toString() ?: "")
}

private fun maskedPansDiffer(a: String?, b: String?): Boolean {
    val keyA = canonicalMaskedPanKey(a) ?: return false
    val keyB = canonicalMaskedPanKey(b) ?: return false
    if (keyA == keyB) return false
    // One side drops the final letter (bullet display mask): the
    // digits agreeing is all the evidence there is, and it agrees.
    val digitsA = keyA.filter { it.isDigit() }
    val digitsB = keyB.filter { it.isDigit() }
    val letterA = keyA.lastOrNull()?.takeIf { it.isLetter() }
    val letterB = keyB.lastOrNull()?.takeIf { it.isLetter() }
    if (digitsA.length < 4 || digitsB.length < 4) {
        // A letter-only mask (ABC****F) shares no digits with the
        // digit form; only a clashing final letter proves two
        // holders. Two letter-only masks compare verbatim above.
        if (digitsA.length < 4 && digitsB.length < 4) return keyA != keyB
        return letterA != null && letterB != null && letterA != letterB
    }
    return digitsA != digitsB ||
        (letterA != null && letterB != null && letterA != letterB)
}

/**
 * True when both sides name a folio/account and they differ.
 * Comparison is on the FULL canonical masked identity, never the
 * last 4 digits alone.
 */
private fun differentFolioOrAccount(
    tx: ParsedTransaction,
    candidate: ExistingTransaction,
): Boolean {
    fun differs(a: String?, b: String?): Boolean {
        val keyA = canonicalMaskedRefKey(a)
        val keyB = canonicalMaskedRefKey(b)
        return keyA != null && keyB != null && keyA != keyB
    }
    // Full-reference hashes decide when both sides carry one:
    // ABC1234 and XYZ1234 mask identically but are different
    // accounts. Scoped to Zerodha-to-Zerodha, whose hash payload
    // names the institution; a PRIMARY/identified pair is the
    // account-change question, handled in dedupEdge, and still
    // counts as different here so near-duplicate matching cannot
    // silently swallow it as an ordinary duplicate.
    if (tx.source == SourceKind.ZERODHA_TRADEBOOK &&
        candidate.source == SourceKind.ZERODHA_TRADEBOOK &&
        !tx.accountHash.isNullOrBlank() &&
        !candidate.accountHash.isNullOrBlank() &&
        !identityHashesAgree(tx.accountHash, candidate.accountHash)
    ) {
        return true
    }
    // MF folio identity hashes decide too: two AMCs' folios can
    // share a mask, and a hash disagreement is proof of two
    // accounts even when the masks agree.
    val txMfHash = tx.rawFields["mfIdentityHash"]
    if (!txMfHash.isNullOrBlank() &&
        !candidate.mfIdentityHash.isNullOrBlank() &&
        !identityHashesAgree(txMfHash, candidate.mfIdentityHash)
    ) {
        return true
    }
    return differs(tx.instrument.folioMasked, candidate.instrument.folioMasked) ||
        differs(tx.accountMasked, candidate.accountMasked)
}

/** Proven relationship between the incoming and stored account. */
private enum class AccountRelation { SAME, DIFFERENT, UNKNOWN }

/**
 * SAME only on positive evidence (an agreeing folio/account
 * ref or identity hash, with nothing disagreeing), DIFFERENT
 * only on positive disagreement, UNKNOWN when either side
 * names no comparable account (a null account candidate is
 * not proof of another account). Oracle preview.py:1443-1461
 * runs same-day conflicts in the row's own account and
 * cross-source conflicts only in another account of the same
 * effective PAN; the gates in dedupEdge mirror that with the
 * evidence Homefolio rows actually carry.
 */
private fun accountRelation(
    tx: ParsedTransaction,
    candidate: ExistingTransaction,
): AccountRelation {
    if (differentFolioOrAccount(tx, candidate)) {
        return AccountRelation.DIFFERENT
    }
    fun agrees(a: String?, b: String?): Boolean {
        val keyA = canonicalMaskedRefKey(a)
        val keyB = canonicalMaskedRefKey(b)
        return keyA != null && keyB != null && keyA == keyB &&
            !isZerodhaPrimary(a)
    }
    val hashAgrees =
        identityHashesAgree(
            tx.rawFields["mfIdentityHash"], candidate.mfIdentityHash,
        ) || (tx.source == SourceKind.ZERODHA_TRADEBOOK &&
            candidate.source == SourceKind.ZERODHA_TRADEBOOK &&
            identityHashesAgree(tx.accountHash, candidate.accountHash))
    return if (hashAgrees ||
        agrees(tx.instrument.folioMasked, candidate.instrument.folioMasked) ||
        agrees(tx.accountMasked, candidate.accountMasked)
    ) {
        AccountRelation.SAME
    } else {
        AccountRelation.UNKNOWN
    }
}

/**
 * Effective PAN of the incoming row's account (Chavanni
 * accounts.py effective_pan = existing account owner, else
 * confirmed, else detected): the row's masked PAN, else the
 * file-level one, else the owner PAN of the existing account
 * this row's account provably is — a Zerodha tradebook naming
 * no PAN still clashes cross-source once its account is known
 * and owned. Derivation requires a SAME-account stored row
 * and one unambiguous owner; it never borrows a PAN from a
 * different account.
 */
private fun effectiveIncomingPan(
    tx: ParsedTransaction,
    filePanMasked: String?,
    existing: List<ExistingTransaction>,
): String? {
    tx.panMasked?.takeIf { it.isNotBlank() }?.let { return it }
    filePanMasked?.takeIf { it.isNotBlank() }?.let { return it }
    val owners = existing
        .filter {
            !it.panMasked.isNullOrBlank() &&
                accountRelation(tx, it) == AccountRelation.SAME
        }
        .mapNotNull { canonicalMaskedPanKey(it.panMasked) }
        .distinct()
    if (owners.size != 1) return null
    return existing.firstOrNull {
        canonicalMaskedPanKey(it.panMasked) == owners.single()
    }?.panMasked
}

/** True for the unidentified-account sentinel (no client id in file). */
private fun isZerodhaPrimary(accountMasked: String?): Boolean =
    canonicalMaskedRefKey(accountMasked) == "ZERODHAPRIMARY"

/**
 * One side is ZERODHA-PRIMARY and the other names an account:
 * the same trades re-imported after the account became known
 * (or the reverse). Neither provably same nor provably
 * different account -- a question, never a silent double.
 */
private fun zerodhaPrimaryCross(
    tx: ParsedTransaction,
    candidate: ExistingTransaction,
): Boolean =
    tx.source == SourceKind.ZERODHA_TRADEBOOK &&
        candidate.source == SourceKind.ZERODHA_TRADEBOOK &&
        isZerodhaPrimary(tx.accountMasked) !=
            isZerodhaPrimary(candidate.accountMasked) &&
        (isZerodhaPrimary(tx.accountMasked) ||
            isZerodhaPrimary(candidate.accountMasked)) &&
        !tx.accountMasked.isNullOrBlank() &&
        !candidate.accountMasked.isNullOrBlank()

private fun differentHolder(tx: ParsedTransaction, candidate: ExistingTransaction): Boolean {
    // Chavanni common.py: holder identity is PAN-only. Blocking on
    // account/folio broke cross-source dedup/settlement (same PAN,
    // broker account vs demat account are different refs).
    return maskedPansDiffer(tx.panMasked, candidate.panMasked)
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
            canonicalMaskedRefKey(holding.instrument.folioMasked).orEmpty(),
            canonicalMaskedRefKey(holding.accountMasked).orEmpty(),
            canonicalMaskedPanKey(holding.panMasked).orEmpty(),
            canonicalAmcKey(holding.rawFields["amc"]),
            holding.rawFields["mfIdentityHash"]?.lowercase().orEmpty(),
            holding.rawFields["holderIdentityHash"]?.lowercase()
                .orEmpty(),
            holding.rawFields["holdingKind"]?.lowercase().orEmpty(),
            holding.quantity?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.price?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.currentValue?.stripTrailingZeros()?.toPlainString().orEmpty(),
            holding.asOfDate?.toString().orEmpty(),
        ).joinToString("|")
        seen.add(key)
    }
}

/** One possible pairing of a file row with a pool candidate. */
private data class DedupEdge(
    val rowIndex: Int,
    val poolIndex: Int,
    val classification: Classification,
    val exact: Boolean,
    val cost: Long,
    val rowKey: String,
    val candidateKey: String,
)

private fun stableCandidateKey(candidate: ExistingTransaction): String = listOf(
    candidate.tradeDate?.toString().orEmpty(),
    candidate.type?.name.orEmpty(),
    candidate.source.name,
    candidate.externalId?.trim()?.uppercase().orEmpty(),
    candidate.instrument.identityKey().orEmpty(),
    candidate.quantity?.stripTrailingZeros()?.toPlainString().orEmpty(),
    candidate.price?.stripTrailingZeros()?.toPlainString().orEmpty(),
    candidate.amount?.stripTrailingZeros()?.toPlainString().orEmpty(),
    candidate.currency?.uppercase().orEmpty(),
    candidate.accountMasked?.uppercase().orEmpty(),
    candidate.accountHash?.lowercase().orEmpty(),
    candidate.panMasked?.uppercase().orEmpty(),
    candidate.id,
).joinToString("|")

private fun stableRowKey(
    tx: ParsedTransaction,
    rowIndex: Int,
    fingerprint: String = tx.fingerprint(),
): String = listOf(
    tx.tradeDate?.toString().orEmpty(),
    tx.type?.name ?: tx.rawType?.trim()?.uppercase().orEmpty(),
    tx.source.name,
    tx.externalId?.trim()?.uppercase().orEmpty(),
    tx.instrument.identityKey().orEmpty(),
    tx.quantity?.stripTrailingZeros()?.toPlainString().orEmpty(),
    tx.price?.stripTrailingZeros()?.toPlainString().orEmpty(),
    tx.amount?.stripTrailingZeros()?.toPlainString().orEmpty(),
    tx.currency?.uppercase().orEmpty(),
    fingerprint,
    rowIndex.toString().padStart(10, '0'),
).joinToString("|")

/**
 * Zerodha dedup-key equality with two legacy equivalences for rows
 * imported before the parity port: a bare-symbol instrument (no
 * exchange stored) matches its EXCHANGE:SYMBOL form, and a ledger
 * external id that may be an order id (the old parser fell back to
 * order_id) does not block a trade-id-less re-import. Qualified
 * NSE vs BSE identities still differ, as do different accounts.
 */
private fun zerodhaDedupKeysMatch(
    tx: ParsedTransaction,
    candidate: ExistingTransaction,
): Boolean {
    // Account scope: full-reference hashes decide when present
    // (masked forms collide across accounts); identified vs
    // identified with different masked refs is a different
    // account. PRIMARY vs identified still matches on the
    // dedup key -- dedupEdge turns that into the account-change
    // duplicate-or-conflict question instead of a silent double.
    if (!tx.accountHash.isNullOrBlank() &&
        !candidate.accountHash.isNullOrBlank() &&
        !identityHashesAgree(tx.accountHash, candidate.accountHash) &&
        !zerodhaPrimaryCross(tx, candidate)
    ) {
        return false
    }
    val txAccount = canonicalMaskedRefKey(tx.accountMasked)
    val candidateAccount = canonicalMaskedRefKey(candidate.accountMasked)
    if (txAccount != null && candidateAccount != null &&
        txAccount != candidateAccount &&
        !zerodhaPrimaryCross(tx, candidate)
    ) {
        return false
    }
    fun instrumentVariants(ref: InstrumentRef): Set<String> {
        val identity = ref.identityKey() ?: return emptySet()
        val variants = mutableSetOf(identity)
        if (ref.isin.isNullOrBlank() && ref.exchange.isNullOrBlank() &&
            ':' !in identity
        ) {
            variants += "NSE:$identity"
            variants += "BSE:$identity"
            variants += "AMFI:$identity"
        }
        return variants
    }
    fun keys(
        type: TxType?,
        ref: InstrumentRef,
        date: java.time.LocalDate?,
        quantity: BigDecimal?,
        amount: BigDecimal?,
        externalId: String?,
        currency: String?,
        includeNoRefVariant: Boolean,
    ): Set<String> {
        val out = mutableSetOf<String>()
        for (instrument in instrumentVariants(ref)) {
            chavanniDedupKey(
                type, instrument, date, quantity, amount, externalId, currency,
            )?.let { out += it }
            if (includeNoRefVariant && !externalId.isNullOrBlank()) {
                chavanniDedupKey(
                    type, instrument, date, quantity, amount, null, currency,
                )?.let { out += it }
            }
        }
        return out
    }
    val txKeys = keys(
        tx.type, tx.instrument, tx.tradeDate, tx.quantity, tx.amount,
        tx.externalId, tx.currency, includeNoRefVariant = false,
    )
    if (txKeys.isEmpty()) return false
    val candidateKeys = keys(
        candidate.type, candidate.instrument, candidate.tradeDate,
        candidate.quantity, candidate.amount, candidate.externalId,
        candidate.currency,
        includeNoRefVariant = tx.externalId.isNullOrBlank(),
    )
    return txKeys.intersect(candidateKeys).isNotEmpty()
}

/**
 * The classification [tx] would get against this one [candidate],
 * or null when they are unrelated. Edge costs encode the preference
 * order of Chavanni common.py:882-905 (same-date first, then
 * own-account, same units, same type, same trade id) adapted to
 * Homefolio's rules: exact duplicate < near duplicate < external-id
 * conflict < near conflict; a ledger candidate beats a batch
 * candidate (it is the row a REPLACE would reverse); fewer
 * differing fields and a nearer date beat more.
 */
private fun dedupEdge(
    tx: ParsedTransaction,
    rowIndex: Int,
    candidate: ExistingTransaction,
    poolIndex: Int,
    config: DedupConfig,
    txFingerprint: String = tx.fingerprint(),
    txLegacyFingerprint: String = tx.legacyFingerprint(),
    candidateFingerprint: String = candidate.effectiveFingerprint(),
    /**
     * Effective PAN of the incoming file's account (Chavanni
     * preview.py `effective_pan_by_key`): the row's masked PAN,
     * or the file-level one. Cross-source conflicts only run
     * when it is known — a Zerodha tradebook naming no PAN does
     * not clash with a CAS folio row, while the CAS naming the
     * PAN does clash with the broker row. That asymmetry is
     * oracle behaviour, recorded in the differential fixtures.
     */
    incomingPanMasked: String? = tx.panMasked,
): DedupEdge? {
    if (differentHolder(tx, candidate)) return null
    // Two identified Zerodha accounts whose masked forms collide
    // (ABC1234 vs XYZ1234, both XXX1234) are different accounts:
    // no fingerprint/external-id/near edge may merge their trades.
    if (tx.source == SourceKind.ZERODHA_TRADEBOOK &&
        candidate.source == SourceKind.ZERODHA_TRADEBOOK &&
        !tx.accountHash.isNullOrBlank() &&
        !candidate.accountHash.isNullOrBlank() &&
        !identityHashesAgree(tx.accountHash, candidate.accountHash) &&
        !zerodhaPrimaryCross(tx, candidate)
    ) {
        return null
    }
    val batchPenalty = if (candidate.id.startsWith("batch:")) 100_000L else 0L
    fun edge(classification: Classification, exact: Boolean, rank: Long, extra: Long = 0L) =
        DedupEdge(
            rowIndex = rowIndex,
            poolIndex = poolIndex,
            classification = classification,
            exact = exact,
            cost = rank * 1_000_000L + batchPenalty + extra,
            rowKey = stableRowKey(tx, rowIndex, txFingerprint),
            candidateKey = stableCandidateKey(candidate),
        )

    // Exact content fingerprint, including the legacy form
    // stored by older builds (before AMC/hash/holder identity
    // joined the fingerprint) so re-imports still dedup.
    if (candidateFingerprint == txFingerprint ||
        candidateFingerprint == txLegacyFingerprint
    ) {
        return edge(
            Classification.Duplicate(
                candidate.id,
                "Identical instrument/date/type/quantity/price/amount",
            ),
            exact = true, rank = 0,
        )
    }

    // Chavanni dedup key (models.py:90-118), Zerodha to Zerodha,
    // account-scoped: type|instrument|date|abs qty|abs amount
    // (+ trade id upper). Price is not in the key, so a re-export
    // with a rounded price but the same amount is the same trade.
    if (tx.source == SourceKind.ZERODHA_TRADEBOOK &&
        candidate.source == SourceKind.ZERODHA_TRADEBOOK &&
        !candidate.id.startsWith("batch:") &&
        zerodhaDedupKeysMatch(tx, candidate)
    ) {
        if (zerodhaPrimaryCross(tx, candidate)) {
            // Same trade, account identity changed: a
            // duplicate-or-conflict question naming both
            // accounts, never a silent second import and never
            // a silent duplicate either (PRIMARY might have
            // been a different account altogether).
            return edge(
                Classification.Conflict(
                    candidate.id,
                    listOf("account"),
                    "Same Zerodha dedup key (type/instrument/date/" +
                        "quantity/amount/trade id) but the account " +
                        "changed (${candidate.accountMasked} in the " +
                        "ledger vs ${tx.accountMasked} in this file); " +
                        "duplicate-or-conflict question: was " +
                        "ZERODHA-PRIMARY this same account?",
                ),
                exact = false, rank = 2,
            )
        }
        return edge(
            Classification.Duplicate(
                candidate.id,
                "Same Zerodha dedup key (type/instrument/date/quantity/" +
                    "amount/trade id) in the same account",
            ),
            exact = true, rank = 1,
        )
    }

    // External id match (same source only: ids collide across brokers).
    if (!tx.externalId.isNullOrBlank() && candidate.source == tx.source &&
        candidate.externalId?.trim()?.equals(tx.externalId.trim(), ignoreCase = true) == true
    ) {
        val differing = differingFields(tx, candidate, config)
        val dateDistance = if (tx.tradeDate != null && candidate.tradeDate != null) {
            minOf(
                kotlin.math.abs(
                    tx.tradeDate.toEpochDay() - candidate.tradeDate.toEpochDay(),
                ),
                999L,
            )
        } else {
            999L
        }
        return if (differing.isEmpty()) {
            edge(
                Classification.Duplicate(
                    candidate.id, "Same ${tx.source} external id ${tx.externalId}",
                ),
                exact = true, rank = 1, extra = dateDistance,
            )
        } else {
            edge(
                Classification.Conflict(
                    candidate.id,
                    differing,
                    "Same external id ${tx.externalId} but " +
                        "${differing.joinToString()} differ(s)",
                ),
                exact = false, rank = 3,
                extra = differing.size * 1_000L + dateDistance,
            )
        }
    }

    // Near matches on instrument + date + type.
    val identity = tx.instrument.identityKey() ?: return null
    if (tx.tradeDate == null || tx.type == null) return null
    if (candidate.instrument.identityKey() != identity) return null
    // Cross-source conflict (Chavanni common.py:1276-1342
    // `_cross_source_conflicts`): an active row in ANOTHER
    // account of the same PAN, within two days, same
    // acquisition/disposal side, exactly the same units and
    // amount within a rupee (or either amount zero), is the
    // same trade reported by two sources — a conflict to ask
    // about, never a silent second import and never a silent
    // duplicate. Depository delivery rows are settled by the
    // settlement rule, not matched row-by-row, and an
    // opening-balance row is never a copy of a purchase.
    // Batch rows never clash cross-source: identical rows in
    // two folios of one statement are both real.
    val relation = accountRelation(tx, candidate)
    val candidateDateForCross = candidate.tradeDate
    // Oracle cross-source proof, all of it: effective PAN
    // known (preview.py:1443-1461 gates on eff_pan), the
    // candidate account's owner PAN exactly that PAN
    // (common.py:1328 `a.owner_pan = ?` — an unknown candidate
    // PAN never passes), and a proven other account (a null
    // account candidate is not another account).
    if (candidateDateForCross != null &&
        !candidate.id.startsWith("batch:") &&
        !incomingPanMasked.isNullOrBlank() &&
        !candidate.panMasked.isNullOrBlank() &&
        !maskedPansDiffer(incomingPanMasked, candidate.panMasked) &&
        relation == AccountRelation.DIFFERENT
    ) {
        val dayGap = kotlin.math.abs(
            tx.tradeDate.toEpochDay() -
                candidateDateForCross.toEpochDay(),
        )
        fun isDepositoryRow(
            source: SourceKind,
            type: TxType?,
        ): Boolean =
            source in setOf(SourceKind.CDSL_CAS, SourceKind.NSDL_CAS) &&
                type in setOf(TxType.TRANSFER_IN, TxType.TRANSFER_OUT)
        val openingOnly = tx.rawFields["opening_balance_only"] == "true" ||
            tx.rawFields["demat_opening_balance"] == "true" ||
            tx.rawFields["openingLot"] == "true"
        // Opening-only candidates are excluded too
        // (common.py:1343-1344): a stored statement balance is
        // never a copy of a purchase.
        val candidateOpeningOnly = candidate.openingOnly
        val currencyDiffersCross = tx.currency != null &&
            candidate.currency != null &&
            !tx.currency.equals(candidate.currency, ignoreCase = true)
        // Oracle amount rule (common.py:1347-1349): within a
        // rupee, or either amount zero. A null Homefolio amount
        // is the stored form of that zero (transfer-out and
        // bonus rows carry no amount), so it closes as zero.
        val amountCloseCross = tx.amount == null ||
            candidate.amount == null ||
            tx.amount.signum() == 0 ||
            candidate.amount.signum() == 0 ||
            tx.amount.abs().subtract(candidate.amount.abs()).abs() <=
                BigDecimal("1.00")
        if (dayGap <= 2 && !openingOnly && !candidateOpeningOnly &&
            !currencyDiffersCross &&
            !isDepositoryRow(tx.source, tx.type) &&
            !isDepositoryRow(candidate.source, candidate.type) &&
            tx.sideForMatch() != null &&
            tx.sideForMatch() == candidate.type?.sideForMatch() &&
            tx.quantity != null && candidate.quantity != null &&
            tx.quantity.abs().compareTo(candidate.quantity.abs()) == 0 &&
            amountCloseCross
        ) {
            return edge(
                Classification.Conflict(
                    candidate.id,
                    (differingFields(tx, candidate, config) + "account")
                        .distinct(),
                    "Cross-source match in another account " +
                        "(${candidate.accountMasked ?: candidate.instrument.folioMasked ?: candidate.source} " +
                        "on $candidateDateForCross): same instrument, " +
                        "units and amount within $dayGap day(s); " +
                        "possible same trade reported by two sources",
                ),
                exact = false, rank = 5, extra = dayGap * 1_000L,
            )
        }
    }
    if (candidate.tradeDate != tx.tradeDate) {
        // Legacy date-shift fallthrough, scoped to the row's
        // OWN account. Cross-account date shifts are the
        // cross-source rule above and only run with an
        // effective PAN and a proven other account of that PAN
        // (preview.py:1443-1461); this fallthrough previously
        // had no PAN condition at all, so a trade in another
        // folio — or another holder's folio whose PAN was
        // unknown on one side — clashed with a 1-2 day shift.
        // What remains is the corrected-statement shape: the
        // same trade reprinted 1-2 days apart in the same
        // account (proven SAME, or account unknown on both
        // sides with a different source printing it), same
        // side, quantity and amount within a rupee.
        // Same-source repeats in a known account (a genuine
        // next-day buy) stay New.
        val candidateDate = candidate.tradeDate ?: return null
        val dayGap = kotlin.math.abs(
            tx.tradeDate.toEpochDay() - candidateDate.toEpochDay(),
        )
        // A different source reprinting the trade is the
        // shape; same-source next-day rows and batch-internal
        // rows are genuine repeats until proven otherwise.
        val ownAccount = !candidate.id.startsWith("batch:") &&
            candidate.source != SourceKind.UNKNOWN &&
            candidate.source != tx.source &&
            (relation == AccountRelation.SAME ||
                (relation == AccountRelation.UNKNOWN &&
                    candidate.accountMasked.isNullOrBlank() &&
                    candidate.instrument.folioMasked.isNullOrBlank() &&
                    tx.accountMasked.isNullOrBlank() &&
                    tx.instrument.folioMasked.isNullOrBlank()))
        val amountClose = tx.amount != null && candidate.amount != null &&
            tx.amount.abs().subtract(candidate.amount.abs()).abs() <=
            java.math.BigDecimal("1.00")
        return if (dayGap in 1..2 && ownAccount &&
            !candidate.openingOnly &&
            tx.sideForMatch() != null &&
            tx.sideForMatch() == candidate.type?.sideForMatch() &&
            tx.quantity.equalsWithin(candidate.quantity, config.quantityTolerance) &&
            amountClose &&
            !tx.printedBalance().differsFrom(candidate.balance, config.quantityTolerance)
        ) {
            edge(
                Classification.Conflict(
                    candidate.id,
                    differingFields(tx, candidate, config),
                    "Same instrument/quantity/amount ${dayGap} day(s) apart " +
                        "in the same account; possible same trade printed " +
                        "with a different date",
                ),
                exact = false, rank = 5, extra = dayGap * 1_000L,
            )
        } else {
            null
        }
    }
    if (candidate.type?.canonicalForMatch() != tx.type.canonicalForMatch()) {
        return null
    }
    // A progressing printed balance proves two identical rows are
    // both real (two SIP mandates); only a repeat with the same
    // balance is a duplicate print. Such candidates are distinct,
    // not conflicts.
    if (tx.printedBalance().differsFrom(candidate.balance, config.quantityTolerance)) {
        return null
    }
    val currencyDiffers = tx.currency != null && candidate.currency != null &&
        !tx.currency.equals(candidate.currency, ignoreCase = true)
    val sameQuantity = tx.quantity.equalsWithin(candidate.quantity, config.quantityTolerance)
    val sameAmount = tx.amount.equalsWithin(candidate.amount, config.moneyTolerance)
    val priceDiffers = tx.price.differsFrom(candidate.price, config.moneyTolerance)
    val amountDiffers = tx.amount.differsFrom(candidate.amount, config.moneyTolerance)
    val quantityDiffers = tx.quantity.differsFrom(candidate.quantity, config.quantityTolerance)
    val samePrice = tx.price.equalsWithin(candidate.price, config.moneyTolerance)
    val differing = differingFields(tx, candidate, config)
    // Same-date near matches are own-account rules
    // (_same_day_conflicts runs in the row's account only).
    // A proven other account reaches a conflict only through
    // the cross-source rule above, with its PAN proof; the
    // amount-differs fallthrough below previously had no PAN
    // or account condition, so identical quantities in two
    // folios with different amounts clashed across holders.
    val ownOrUnknown = relation != AccountRelation.DIFFERENT
    return when {
        // Same numbers in a different currency are not the same
        // transaction; surface as a conflict for review rather
        // than deduping a USD row against an INR row.
        ownOrUnknown && currencyDiffers &&
            (sameQuantity || sameAmount) -> edge(
            Classification.Conflict(
                candidate.id,
                differing,
                "Same instrument/date/type but currency differs " +
                    "(${candidate.currency} vs ${tx.currency})",
            ),
            exact = false, rank = 4, extra = differing.size * 1_000L,
        )
        // Identical material fields, possibly from another source
        // (Groww vs CAS, broker vs generic CSV): one transaction,
        // not two. Cash rows have no quantity, so amount equality
        // alone decides there. Identical SIPs in different
        // folios/accounts are both real; near-match must not
        // swallow the second.
        !differentFolioOrAccount(tx, candidate) &&
            ((sameQuantity && (sameAmount || samePrice) && !priceDiffers && !amountDiffers) ||
                (tx.quantity == null && candidate.quantity == null && sameAmount &&
                    !priceDiffers)) -> edge(
            Classification.Duplicate(
                candidate.id,
                "Same instrument/date/type/quantity/amount as an existing row",
            ),
            exact = false, rank = 2,
        )
        ownOrUnknown && sameQuantity &&
            (priceDiffers || amountDiffers) -> edge(
            Classification.Conflict(
                candidate.id,
                differing,
                "Same instrument/date/type/quantity but price/amount differ",
            ),
            exact = false, rank = 4, extra = differing.size * 1_000L,
        )
        ownOrUnknown && sameAmount && quantityDiffers -> edge(
            Classification.Conflict(
                candidate.id,
                differing,
                "Same instrument/date/type/amount but quantity differs",
            ),
            exact = false, rank = 4, extra = differing.size * 1_000L,
        )
        // Same-day conflict breadth (Chavanni common.py
        // _same_day_conflicts): a corrected row whose quantity
        // AND amount both changed is still the same trade to ask
        // about, unless both rows carry trade ids and they differ
        // (two proven distinct trades) or they sit in different
        // folios/accounts (two proven distinct holdings).
        quantityDiffers && amountDiffers &&
            !candidate.id.startsWith("batch:") &&
            !differentFolioOrAccount(tx, candidate) &&
            !(tx.externalId != null && candidate.externalId != null &&
                !tx.externalId.trim().equals(
                    candidate.externalId.trim(), ignoreCase = true,
                )) -> edge(
            Classification.Conflict(
                candidate.id,
                differing,
                "Same instrument/date/type but quantity and amount " +
                    "differ; possible corrected row",
            ),
            exact = false, rank = 6, extra = differing.size * 1_000L,
        )
        else -> null
    }
}

/**
 * Global one-to-one assignment (Chavanni common.py:730-1189,
 * `_best_conflict_assignment`): maximise matched rows, then
 * minimise total edge cost, with deterministic stable tie-breaking
 * (content keys, never pool order except for truly identical
 * candidates). Solved as min-cost max-flow per connected
 * component (common.py:984-1005), so the usual tiny clash groups
 * stay tiny. Divergence: Chavanni groups identical rows into
 * capacities for >64 entries (common.py:830-843); Homefolio solves
 * per row, which gives the same optimum but is slower on a file
 * with thousands of mutually clashing rows.
 */
private fun solveDedupAssignment(edges: List<DedupEdge>): Map<Int, DedupEdge> {
    if (edges.isEmpty()) return emptyMap()
    val sorted = edges.sortedWith(
        compareBy({ it.rowKey }, { it.candidateKey }, { it.rowIndex }, { it.poolIndex }),
    )
    // Connected components over (row, candidate) bipartite graph.
    val rowsByCandidate = sorted.groupBy { it.poolIndex }
    val edgesByRow = sorted.groupBy { it.rowIndex }
    val seenRows = mutableSetOf<Int>()
    val result = mutableMapOf<Int, DedupEdge>()
    for (seed in sorted) {
        if (seed.rowIndex in seenRows) continue
        val componentRows = mutableSetOf<Int>()
        val componentCandidates = mutableSetOf<Int>()
        val stack = mutableListOf(seed.rowIndex)
        while (stack.isNotEmpty()) {
            val row = stack.removeAt(stack.lastIndex)
            if (!componentRows.add(row)) continue
            for (edge in edgesByRow[row].orEmpty()) {
                if (componentCandidates.add(edge.poolIndex)) {
                    for (other in rowsByCandidate[edge.poolIndex].orEmpty()) {
                        if (other.rowIndex !in componentRows) stack += other.rowIndex
                    }
                }
            }
        }
        seenRows += componentRows
        val componentEdges = sorted.filter {
            it.rowIndex in componentRows && it.poolIndex in componentCandidates
        }
        result += minCostAssignment(componentEdges)
    }
    return result
}

/** Min-cost max-flow on one component; unit capacities both sides. */
private fun minCostAssignment(edges: List<DedupEdge>): Map<Int, DedupEdge> {
    val rowIds = edges.map { it.rowIndex }.distinct()
        .sortedBy { row -> edges.first { it.rowIndex == row }.rowKey }
    val candidateIds = edges.map { it.poolIndex }.distinct()
        .sortedBy { pool -> edges.first { it.poolIndex == pool }.candidateKey }
    val rowNode = rowIds.mapIndexed { i, row -> row to i + 1 }.toMap()
    val candidateNode = candidateIds
        .mapIndexed { i, pool -> pool to rowIds.size + i + 1 }.toMap()
    val nodeCount = rowIds.size + candidateIds.size + 2
    val source = 0
    val sink = nodeCount - 1

    class FlowEdge(val to: Int, val rev: Int, var cap: Int, val cost: Long)

    val graph = Array(nodeCount) { mutableListOf<FlowEdge>() }
    fun addEdge(from: Int, to: Int, cap: Int, cost: Long): FlowEdge {
        val forward = FlowEdge(to, graph[to].size, cap, cost)
        val backward = FlowEdge(from, graph[from].size, 0, -cost)
        graph[from] += forward
        graph[to] += backward
        return forward
    }
    for (row in rowIds) addEdge(source, rowNode.getValue(row), 1, 0)
    for (pool in candidateIds) addEdge(candidateNode.getValue(pool), sink, 1, 0)
    val edgeRefs = edges.map { edge ->
        edge to addEdge(
            rowNode.getValue(edge.rowIndex),
            candidateNode.getValue(edge.poolIndex),
            1, edge.cost,
        )
    }

    // Successive shortest augmenting paths (Dijkstra + potentials),
    // as in common.py:1029-1075. Augmenting while a path exists
    // maximises cardinality first; shortest paths minimise cost.
    val potential = LongArray(nodeCount)
    while (true) {
        val dist = LongArray(nodeCount) { Long.MAX_VALUE }
        val prevNode = IntArray(nodeCount) { -1 }
        val prevEdge = arrayOfNulls<FlowEdge>(nodeCount)
        dist[source] = 0
        val queue = java.util.PriorityQueue<Pair<Long, Int>>(
            compareBy({ it.first }, { it.second }),
        )
        queue += 0L to source
        while (queue.isNotEmpty()) {
            val (d, u) = queue.poll()
            if (d != dist[u]) continue
            for (edge in graph[u]) {
                if (edge.cap <= 0) continue
                val nd = d + edge.cost + potential[u] - potential[edge.to]
                if (nd < dist[edge.to]) {
                    dist[edge.to] = nd
                    prevNode[edge.to] = u
                    prevEdge[edge.to] = edge
                    queue += nd to edge.to
                }
            }
        }
        if (dist[sink] == Long.MAX_VALUE) break
        for (i in 0 until nodeCount) {
            if (dist[i] < Long.MAX_VALUE) potential[i] += dist[i]
        }
        var v = sink
        while (v != source) {
            val edge = prevEdge[v]!!
            edge.cap -= 1
            graph[v][edge.rev].cap += 1
            v = prevNode[v]
        }
    }
    return edgeRefs.filter { (_, flow) -> flow.cap == 0 }
        .associate { (edge, _) -> edge.rowIndex to edge }
}

/**
 * Acquisition/disposal side for cross-source matching
 * (oracle ACQUISITION_TYPES / DISPOSAL_TYPES, common.py:52-67:
 * OPENING_LOT, BUY, DIVIDEND_REINVEST, SWITCH_IN,
 * SWITCH_IN_MERGER, SEGREGATION, SGB_ISSUE, TRANSFER_IN,
 * RSU_VEST vs SELL, SWITCH_OUT, SWITCH_OUT_MERGER,
 * REDEMPTION, TRANSFER_OUT).
 */
private fun TxType.sideForMatch(): TxType? = when (this) {
    TxType.BUY, TxType.PURCHASE, TxType.DIVIDEND_REINVEST,
    TxType.SWITCH_IN, TxType.TRANSFER_IN,
    // Stored segregation/bonus credits read back as
    // CORPORATE_ACTION (or TransferIn); both are
    // acquisition-side in the oracle set.
    TxType.CORPORATE_ACTION -> TxType.BUY
    TxType.SELL, TxType.REDEMPTION, TxType.SWITCH_OUT, TxType.TRANSFER_OUT ->
        TxType.SELL
    else -> null
}

/**
 * Side of an incoming row, honouring the raw MF type where
 * Homefolio's TxType collapses oracle types: SEGREGATION and
 * SWITCH_IN_MERGER are acquisition-side (their TxTypes are
 * CORPORATE_ACTION / SWITCH_IN / TRANSFER_IN), a bonus is a
 * BUY, and gift/transmission/merger-out rows are disposals
 * even when a classifier left a corporate-action type on
 * them.
 */
private fun ParsedTransaction.sideForMatch(): TxType? =
    when (rawFields["mfRawType"]?.trim()?.uppercase()) {
        "SEGREGATION", "SWITCH_IN_MERGER", "DIVIDEND_REINVEST",
        "BONUS", "GIFT_IN", "TRANSMISSION_IN", "PURCHASE",
        "PURCHASE_SIP", "SWITCH_IN" -> TxType.BUY
        "SWITCH_OUT_MERGER", "GIFT_OUT", "TRANSMISSION_OUT",
        "REDEMPTION", "SWITCH_OUT" -> TxType.SELL
        else -> type?.sideForMatch()
    }

private fun TxType.canonicalForMatch(): TxType = when (this) {
    // A switch leg lands in the ledger as a buy/sell; match it as one.
    // A reinvestment imported before the marker exists reads back
    // as PURCHASE/BUY, so near-match canonicalises it to BUY too:
    // re-importing that statement dedups/conflicts against the
    // legacy row instead of double-counting the lot.
    TxType.PURCHASE, TxType.SWITCH_IN, TxType.DIVIDEND_REINVEST ->
        TxType.BUY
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
    /**
     * Import the unexplained remainder of a partly-settled
     * depository row (quantity reduced to the remainder, amount
     * unknown). Default false: the remainder is the user's
     * question, never auto-imported.
     */
    val includeSettledRemainder: Boolean = false,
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
 *
 * [blockers] is the pre-validation verdict (Chavanni common.py:137-181
 * `commit_blockers` + commit.py:399-470 `prepare_commit`): when it is
 * non-empty the commit must not execute at all — preview again or answer
 * the named question first. Blocked rows are also excluded from
 * [entries], so even a caller that ignores [blockers] cannot insert a
 * row whose REPLACE target is gone or already claimed.
 */
data class CommitPlan(
    val commitId: String,
    val source: SourceKind,
    val fileName: String?,
    val entries: List<PlannedEntry>,
    val skipped: List<SkippedEntry>,
    val holdings: List<ParsedHolding>,
    val replacedSnapshots: List<ExistingTransaction>,
    /** Holdings that cannot commit (no quantity / no identity), named. */
    val skippedHoldings: List<Pair<ParsedHolding, String>> = emptyList(),
    /** Pre-validation blockers; non-empty means do not commit. */
    val blockers: List<String> = emptyList(),
    /** Earlier preview rows superseded by a batch-internal REPLACE. */
    val supersededIndexes: Set<Int> = emptySet(),
    /**
     * Stored rows the statement cancels: the commit reverses
     * these (snapshots kept so undo can restore them, exactly
     * like [replacedSnapshots]).
     */
    val cancelledRemovals: List<ExistingTransaction> = emptyList(),
    /**
     * Cancelled legs to remember with this commit (Chavanni
     * commit.py:1715-1723 summary.$.cancelled), so a later
     * statement still showing the reversed row cannot resurrect
     * it. Empty when the file was already imported: its legs
     * are already remembered under the original commit.
     */
    val cancelledLegs: List<CancelledLeg> = emptyList(),
    /** The file was already committed; this plan inserts nothing. */
    val alreadyImported: Boolean = false,
)

/**
 * Everything still missing or stale before [preview] can commit, in
 * one list — the transliteration of Chavanni common.py:137-181.
 * Conflicts never block (their preselected skip settles them,
 * common.py:146-148); an unanswered partly-settled remainder does
 * (the depository question, common.py:172-179), as do answers that
 * name rows the preview does not have, a REPLACE claimed twice for
 * one ledger row, and a preview whose duplicate/replace targets
 * have left the ledger since it was built (commit.py:857-902
 * `_check_duplicate_is_held`, commit.py:1287-1305 replace target
 * reversed, commit.py:1656-1704 `_check_new_rows_are_still_new`).
 *
 * [existing] must be the ledger as it is NOW, not as it was at
 * preview time; pass the same list the commit will execute
 * against. An empty list means "not supplied" and disables the
 * stale-target checks (a REPLACE then still blocks, because its
 * snapshot cannot be taken).
 */
fun commitBlockers(
    preview: ImportPreview,
    existing: List<ExistingTransaction> = emptyList(),
    options: CommitOptions = CommitOptions(),
): List<String> = buildCommitPlan(
    preview, existing, options,
) { "blockers-probe" }.blockers


/** Chavanni ledger/listing.py:40-45 `_normalize_ticker`. */
private fun normalizeTickerForIsinCheck(raw: String?): String {
    var text = raw?.trim()?.uppercase().orEmpty()
    for (suffix in listOf("-EQ", "-BE", ".NS", ".BO")) {
        if (text.endsWith(suffix)) text = text.dropLast(suffix.length)
    }
    return text
}

/**
 * Chavanni pipeline/preview.py `_refuse_blank_isin_beside_isin`
 * (cc0c2e1), as a commit blocker: rows without an ISIN whose symbol
 * also appears on rows with one would save as a second share, so
 * the commit is refused naming the symbol and ISINs. The ISIN is
 * not filled in (one match in a file is no proof; a split changes
 * it). Only rows that would actually insert are refused - excluded,
 * duplicate, settled, needs-review and conflict-skip rows add
 * nothing. Rows that go to a saved share without an ISIN are
 * allowed when every ISIN beside them already has a share in the
 * ledger rows supplied. Holdings count on both sides (Chavanni's
 * instruments map covers snapshots too). Classified divergences:
 * core ingest has no instrument-question / different-share answer
 * state, no instrument kind or AMFI code on [InstrumentRef], so
 * Chavanni's different-share, kind-keyed and AMFI-code exemptions
 * cannot be honoured here; excluding the row in review is the
 * answer that settles it.
 */
private fun blankIsinBesideIsinBlocker(
    preview: ImportPreview,
    existing: List<ExistingTransaction>,
    options: CommitOptions,
): String? {
    fun shareKey(symbol: String?, currency: String?): Pair<String, String>? {
        val normalized = normalizeTickerForIsinCheck(symbol)
        if (normalized.isEmpty()) return null
        return normalized to (currency?.trim()?.uppercase()
            ?.ifEmpty { null } ?: "INR")
    }
    // Chavanni's instruments map covers snapshots as well as
    // events, so ISINs beside a blank row can come from a holding
    // and a committable blank-ISIN holding is itself refused.
    val isinsByShare = mutableMapOf<Pair<String, String>, MutableSet<String>>()
    fun noteIsin(symbol: String?, currency: String?, isin: String?) {
        val clean = isin?.trim()?.uppercase()?.ifEmpty { null } ?: return
        val key = shareKey(symbol, currency) ?: return
        isinsByShare.getOrPut(key) { mutableSetOf() } += clean
    }
    for (row in preview.transactions) {
        noteIsin(
            row.transaction.instrument.symbol,
            row.transaction.currency,
            row.transaction.instrument.isin,
        )
    }
    for (holding in preview.holdings) {
        noteIsin(holding.instrument.symbol, null, holding.instrument.isin)
    }
    if (isinsByShare.isEmpty()) return null
    fun wouldInsert(row: ClassifiedTransaction): Boolean {
        if (row.index in options.excludedIndexes) return false
        val tx = row.transaction
        if (tx.instrument.identityKey() == null) return false
        if (!options.includeNeedsReview &&
            (tx.type == null || tx.tradeDate == null || tx.confidence <= 0.0)
        ) {
            return false
        }
        return when (val classification = row.classification) {
            Classification.New -> true
            is Classification.Duplicate -> options.includeDuplicates
            is Classification.Settled ->
                !classification.fullySettled && options.includeSettledRemainder
            is Classification.Conflict ->
                (options.conflictResolutions[row.index]
                    ?: ConflictResolution.SKIP) != ConflictResolution.SKIP
        }
    }
    val refused = mutableMapOf<String, MutableSet<String>>()
    fun refuseBlank(symbol: String?, currency: String?) {
        val key = shareKey(symbol, currency) ?: return
        val beside = isinsByShare[key] ?: return
        val savedWithoutIsin = existing.any { candidate ->
            candidate.instrument.isin.isNullOrBlank() &&
                shareKey(candidate.instrument.symbol, candidate.currency) == key
        }
        val everyBesideSaved = beside.all { isin ->
            existing.any {
                it.instrument.isin?.trim()?.uppercase() == isin
            }
        }
        if (savedWithoutIsin && everyBesideSaved) return
        refused.getOrPut(key.first) { mutableSetOf() } += beside
    }
    for (row in preview.transactions) {
        val tx = row.transaction
        if (!tx.instrument.isin.isNullOrBlank()) continue
        if (!wouldInsert(row)) continue
        refuseBlank(tx.instrument.symbol, tx.currency)
    }
    for (holding in preview.holdings) {
        if (!holding.instrument.isin.isNullOrBlank()) continue
        // Only holdings the commit would actually add (same gate
        // as buildCommitPlan's committable partition).
        if (holding.quantity == null || holding.quantity.signum() <= 0 ||
            holding.instrument.identityKey() == null
        ) {
            continue
        }
        refuseBlank(holding.instrument.symbol, null)
    }
    if (refused.isEmpty()) return null
    val named = refused.entries.sortedBy { it.key }.joinToString("; ") {
        "${it.key} (${it.value.sorted().joinToString()})"
    }
    return "Rows without an ISIN have the same symbol as rows with " +
        "one: $named. Nothing was saved. Fill in the ISIN on those " +
        "rows (the one that applied on the trade date) and import " +
        "the file again, or exclude those rows in review. If you " +
        "already imported these trades, undo that import first, or " +
        "they will be counted twice."
}

fun buildCommitPlan(
    preview: ImportPreview,
    existing: List<ExistingTransaction> = emptyList(),
    options: CommitOptions = CommitOptions(),
    idGenerator: IdGenerator = UuidIdGenerator,
): CommitPlan {
    if (preview.alreadyImported) {
        // Chavanni commit.py:724-732: an already-committed file
        // returns already_imported before any validation or
        // write — no inserts, no holding snapshots, no
        // cancelled-leg removals re-applied, whatever review
        // answers were supplied. Resolving its conflicts needs
        // a forced re-parse, not this commit.
        return CommitPlan(
            commitId = idGenerator.nextId(),
            source = preview.source,
            fileName = sanitizedImportFileName(preview.fileName),
            entries = emptyList(),
            skipped = preview.transactions.map { row ->
                SkippedEntry(
                    row.index,
                    "Already imported: this exact file was " +
                        "committed before; nothing was added",
                )
            },
            holdings = emptyList(),
            replacedSnapshots = emptyList(),
            alreadyImported = true,
        )
    }
    val entries = mutableListOf<PlannedEntry>()
    val skipped = mutableListOf<SkippedEntry>()
    val replaced = mutableListOf<ExistingTransaction>()
    val blockers = mutableListOf<String>()
    val superseded = mutableSetOf<Int>()
    val replacedExistingIds = mutableSetOf<String>()
    val existingById = existing.associateBy { it.id }
    val rowsByIndex = preview.transactions.associateBy { it.index }
    // Candidate ids the preview itself references: a New row matching
    // one of these is the known extra occurrence, not staleness.
    // Chavanni commit.py:1668-1672 uses a last_event_id watermark for
    // this; Homefolio previews carry no watermark, so referenced ids
    // are the exemption (see stale-New check below).
    val referencedIds = preview.transactions.mapNotNull { row ->
        when (val c = row.classification) {
            is Classification.Duplicate -> c.existingId
            is Classification.Conflict -> c.existingId
            else -> null
        }
    }.toSet()

    // Answers naming rows that are not in this preview are stale
    // review state (commit.py:437-456 linked-account change is the
    // same shape: refuse and preview again, never guess).
    for (index in options.excludedIndexes.sorted()) {
        if (index !in rowsByIndex) {
            blockers += "Review exclusion names row $index, which is not " +
                "in this preview. Preview the file again."
        }
    }
    for ((index, _) in options.conflictResolutions.toSortedMap()) {
        val row = rowsByIndex[index]
        when {
            row == null -> blockers += "Conflict answer names row $index, " +
                "which is not in this preview. Preview the file again."
            row.classification !is Classification.Conflict ->
                blockers += "Conflict answer names row $index, which is " +
                    "not a conflict in this preview. Preview the file again."
        }
    }

    blankIsinBesideIsinBlocker(preview, existing, options)
        ?.let { blockers += it }

    fun batchTargetIndex(existingId: String): Int? =
        existingId.removePrefix("batch:").takeIf {
            existingId.startsWith("batch:")
        }?.toIntOrNull()

    for (row in preview.transactions) {
        if (row.index in options.excludedIndexes) {
            skipped += SkippedEntry(row.index, "Excluded by user in review")
            continue
        }
        val tx = row.transaction
        // Commit guard: a quantity-bearing row with no quantity can
        // never insert; name it instead of failing the whole commit.
        if (tx.type in setOf(
                TxType.BUY, TxType.SELL, TxType.PURCHASE, TxType.REDEMPTION,
                TxType.DIVIDEND_REINVEST,
                TxType.SWITCH_IN, TxType.SWITCH_OUT,
                TxType.TRANSFER_IN, TxType.TRANSFER_OUT,
            ) && (tx.quantity == null || tx.quantity.signum() <= 0)
        ) {
            skipped += SkippedEntry(
                row.index,
                "Units unknown for this row; excluded from commit - " +
                    "add it manually with the quantity from the statement",
            )
            continue
        }
        if (tx.instrument.identityKey() == null) {
            skipped += SkippedEntry(
                row.index,
                "No ISIN, symbol or folio identity for this row; " +
                    "excluded from commit - identify the holding in review",
            )
            continue
        }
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
        // Stale-preview revalidation against the current ledger.
        when (val classification = row.classification) {
            is Classification.Duplicate -> {
                val batchIndex = batchTargetIndex(classification.existingId)
                when {
                    batchIndex != null && (batchIndex >= row.index ||
                        batchIndex !in rowsByIndex) -> blockers +=
                        "Row ${row.index} was a duplicate of batch row " +
                            "$batchIndex, which is not an earlier row of " +
                            "this preview. Preview the file again."
                    // Duplicates explained by cancelled-leg
                    // memory or by the file hash name no ledger
                    // row; there is no target that could go stale.
                    batchIndex == null && existing.isNotEmpty() &&
                        !classification.existingId.startsWith("cancelled:") &&
                        !classification.existingId.startsWith("file:") &&
                        classification.existingId !in existingById ->
                        blockers += "Row ${row.index} was a duplicate of " +
                            "a ledger row that is no longer there. " +
                            "Preview the file again."
                }
            }
            Classification.New -> {
                if (existing.isNotEmpty()) {
                    val nowMatches = existing.firstOrNull { candidate ->
                        candidate.id !in referencedIds &&
                            dedupEdge(
                                tx, row.index, candidate, 0,
                                DedupConfig(),
                                incomingPanMasked = effectiveIncomingPan(
                                    tx, preview.panMasked, existing,
                                ),
                            ) != null
                    }
                    if (nowMatches != null) {
                        blockers += "Row ${row.index} was new at preview " +
                            "but now matches a ledger row added since. " +
                            "Preview the file again so the conflict is shown."
                        skipped += SkippedEntry(
                            row.index,
                            "Stale preview: this row now matches the ledger",
                        )
                        continue
                    }
                }
            }
            is Classification.Settled -> {
                if (!classification.fullySettled &&
                    !options.includeSettledRemainder
                ) {
                    blockers += "Answer: choose Add or Skip for the " +
                        "unmatched depository remainder on row " +
                        "${row.index} (${classification.reason}). " +
                        "Exclude the row to skip it."
                }
            }
            is Classification.Conflict -> Unit
        }
        when (val classification = row.classification) {
            Classification.New ->
                entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)

            is Classification.Duplicate -> if (options.includeDuplicates) {
                entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)
            } else {
                skipped += SkippedEntry(row.index, "Duplicate of ${classification.existingId}: ${classification.reason}")
            }

            is Classification.Settled -> when {
                classification.fullySettled -> skipped += SkippedEntry(
                    row.index, "Settled: ${classification.reason}",
                )
                options.includeSettledRemainder -> entries += PlannedEntry(
                    row.index,
                    tx.copy(
                        quantity = classification.remainderQuantity,
                        price = null,
                        amount = null,
                        warnings = tx.warnings +
                            "Only the unsettled remainder was imported; " +
                            "cost is unknown",
                    ),
                    PlannedAction.Insert,
                )
                else -> skipped += SkippedEntry(
                    row.index,
                    "Partly settled, remainder needs an answer: " +
                        classification.reason,
                )
            }

            is Classification.Conflict -> when (
                options.conflictResolutions[row.index] ?: ConflictResolution.SKIP
            ) {
                ConflictResolution.SKIP ->
                    skipped += SkippedEntry(row.index, "Unresolved conflict with ${classification.existingId}")

                ConflictResolution.IMPORT_AS_NEW ->
                    entries += PlannedEntry(row.index, row.transaction, PlannedAction.Insert)

                ConflictResolution.REPLACE_EXISTING -> {
                    // REPLACE is one-to-one (commit.py:941-978
                    // replace_targets/used_targets): one ledger row
                    // is replaced by at most one statement row, and
                    // the target the user chose must still be there
                    // (commit.py:1287-1305). The old code degraded a
                    // missing target to a plain insert — silently
                    // keeping both rows — and let two rows replace
                    // the same ledger row.
                    val batchIndex = batchTargetIndex(classification.existingId)
                    when {
                        batchIndex != null -> {
                            val earlierEntry = entries.firstOrNull {
                                it.previewIndex == batchIndex
                            }
                            if (batchIndex >= row.index ||
                                batchIndex !in rowsByIndex ||
                                earlierEntry == null ||
                                batchIndex in superseded
                            ) {
                                blockers += "Row ${row.index} would replace " +
                                    "batch row $batchIndex, which will not " +
                                    "be imported, so there is nothing to " +
                                    "replace. Preview the file again."
                                skipped += SkippedEntry(
                                    row.index,
                                    "Replace target is not being imported; " +
                                        "preview the file again",
                                )
                            } else {
                                entries.remove(earlierEntry)
                                superseded += batchIndex
                                skipped += SkippedEntry(
                                    batchIndex,
                                    "Superseded by row ${row.index} " +
                                        "(replace within this file)",
                                )
                                val earlierAction = earlierEntry.action
                                if (earlierAction is PlannedAction.Replace) {
                                    // The superseded row was itself
                                    // replacing a ledger row; that
                                    // replacement no longer happens.
                                    replacedExistingIds -= earlierAction.existingId
                                    replaced.removeAll {
                                        it.id == earlierAction.existingId
                                    }
                                }
                                entries += PlannedEntry(
                                    row.index, row.transaction,
                                    PlannedAction.Insert,
                                )
                            }
                        }
                        classification.existingId in replacedExistingIds -> {
                            blockers += "Rows would replace the same " +
                                "ledger row twice (row ${row.index} is " +
                                "the second). Choose skip or keep-both " +
                                "for one of them."
                            skipped += SkippedEntry(
                                row.index,
                                "Ledger row already replaced by an " +
                                    "earlier row in this commit",
                            )
                        }
                        else -> {
                            val snapshot = existingById[classification.existingId]
                            if (snapshot == null) {
                                blockers += "Row ${row.index} would replace " +
                                    "a ledger row that is no longer there " +
                                    "(changed or deleted after the " +
                                    "preview). Preview the file again."
                                skipped += SkippedEntry(
                                    row.index,
                                    "Replace target is gone; preview " +
                                        "the file again",
                                )
                            } else {
                                replacedExistingIds += classification.existingId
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
        }
    }

    val (committableHoldings, skippedHoldings) = preview.holdings
        .partition { it.quantity != null && it.quantity.signum() > 0 &&
            it.instrument.identityKey() != null }
    // Cancelled-leg removals: a target a REPLACE decision already
    // reverses is not reversed twice; a target that left the
    // ledger since preview blocks (preview again), never a
    // silent skip that would keep a cancelled trade.
    val cancelledRemovals = mutableListOf<ExistingTransaction>()
    for (match in preview.cancelledMatches) {
        if (match.existingId in replacedExistingIds) continue
        if (match.existingId in cancelledRemovals.map { it.id }) continue
        val snapshot = existingById[match.existingId]
        if (snapshot == null) {
            if (existing.isNotEmpty()) {
                blockers += "A transaction this statement cancels " +
                    "is no longer in the ledger. Preview the file " +
                    "again."
            }
            continue
        }
        cancelledRemovals += snapshot
    }
    return CommitPlan(
        commitId = idGenerator.nextId(),
        source = preview.source,
        fileName = sanitizedImportFileName(preview.fileName),
        entries = entries,
        skipped = skipped,
        holdings = committableHoldings,
        replacedSnapshots = replaced,
        skippedHoldings = skippedHoldings.map { holding ->
            holding to when {
                holding.asOfDate != null && holding.asOfDate.isAfter(
                    java.time.LocalDate.now(
                        java.time.ZoneId.of("Asia/Kolkata"),
                    ),
                ) ->
                    "As-of date ${holding.asOfDate} is after today; " +
                        "not added - verify the statement date in review"
                holding.quantity == null || holding.quantity.signum() <= 0 ->
                    "Units unknown (UCC/folio row without a quantity); " +
                        "not added - check the statement's MF folio section"
                else ->
                    "No ISIN or folio identity; not added - " +
                        "identify this holding in review"
            }
        },
        blockers = blockers,
        supersededIndexes = superseded,
        cancelledRemovals = cancelledRemovals,
        cancelledLegs = preview.cancelled,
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
    /**
     * Stored rows the commit removed as statement-cancelled.
     * Undo restores them alongside [replacedSnapshots]:
     * without them, undoing the cancelling import left the
     * ledger with neither the cancelled row nor its removal
     * explained.
     */
    val cancelledRemovals: List<ExistingTransaction> = emptyList(),
)

fun undoTokenFor(plan: CommitPlan, insertedIds: List<String>): UndoToken {
    // A blocked plan must never have executed (prepare_commit
    // raises before any write, commit.py:459-461); minting an undo
    // token for one would bless a commit that should not exist.
    require(plan.blockers.isEmpty()) {
        "a blocked commit plan cannot produce an undo token: " +
            plan.blockers.joinToString("; ")
    }
    require(insertedIds.size == plan.entries.size) {
        "insertedIds (${insertedIds.size}) must align with plan entries (${plan.entries.size})"
    }
    return UndoToken(
        commitId = plan.commitId,
        source = plan.source,
        insertedIds = insertedIds,
        insertedFingerprints = plan.entries.map { it.transaction.fingerprint() },
        replacedSnapshots = plan.replacedSnapshots,
        cancelledRemovals = plan.cancelledRemovals,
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
        restore = token.replacedSnapshots + token.cancelledRemovals,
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
                    // Preview index included: two identical rows
                    // (genuine twin instalments) share a fingerprint,
                    // and identical reversal external ids would
                    // dedup-collide so only one leg ever landed.
                    externalId = "undo:${token.commitId}:" +
                        "${entry.previewIndex}:${tx.fingerprint().take(16)}",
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
            restore = token.replacedSnapshots +
                token.cancelledRemovals,
            reversals = reversals,
            warnings = warnings,
        )
    }
}
