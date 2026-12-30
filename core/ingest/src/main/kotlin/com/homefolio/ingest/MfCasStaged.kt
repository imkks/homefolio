package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * MF CAS staged per-scheme buffer, transliterated from Chavanni
 * (static plain-text oracle; citations are Chavanni file:line).
 *
 * Order inside one scheme block (cas_pdf.py:_parse_mf_cas staged
 * buffer, cas_pdf.py:993-1155, fed by mfcentral_cas.py:
 * _finalize_scheme mfcentral_cas.py:965-1030):
 * classify -> page-break dedupe -> sign-fix -> running balance
 * (those three in Cas.kt finalizeTx, in that order) -> reversal
 * matching -> stamp-duty/STT proportional allocation -> emit
 * (this file, at scheme-block end).
 *
 * Rows arrive here already classified; the Chavanni raw type
 * (casparser TransactionType name) rides in rawFields["mfRawType"],
 * signed units/amount in rawFields["signedUnits"/"signedAmount"]
 * (Homefolio magnitudes + type carry direction in the model).
 *
 * Documented Homefolio divergences kept on purpose:
 *  - an unallocated stamp-duty/STT row (no same-date eligible leg)
 *    is kept as a standalone CHARGE for review instead of being
 *    silently dropped (the oracle allocation at cas_pdf.py:1163-1180
 *    simply never emits it);
 *  - MISC rows are auto-excluded, counted in skippedRows with one
 *    aggregated warning, exactly as cas_pdf.py:1083-1084 drops
 *    them before staging: administrative entries (address/KRA
 *    updates, nominee registration, bare cancelled, KYC/mandate
 *    changes — casparser _classify.py:92-100 units-null -> MISC,
 *    mfcentral_cas.py:673-693 zero-unit admin -> MISC) are not
 *    recorded as trades and must never surface as NeedsReview rows
 *    blocking the import. An UNKNOWN row that likewise moves
 *    nothing (quantity and amount both null/zero; _classify.py:
 *    142-143 explicit zero units) is auto-excluded the same way;
 *    UNKNOWN with figures stays a review copy (possible misread
 *    trade). TDS stays visible as a type=null, non-committable
 *    review copy: it is a tax credit, not an expense, so it is
 *    never a committable CHARGE/Fee (decision flagged for
 *    Keshav/Shantanu to reverse explicitly if they want the old
 *    CHARGE behaviour back). None of TDS/MISC/UNKNOWN ever enter
 *    the reversal pool: they cannot cancel a staged leg, be
 *    cancelled, or be emitted as cancelled legs, exactly as the
 *    oracle never stages them.
 *
 * Fees follow cas_pdf.py exactly: `charges` is the oracle `fees`
 * field (allocated stamp duty only, defaulting to Decimal 0 for
 * every emitted event, cas_pdf.py:1201 — so a committable row
 * carries charges=0, never null, when no stamp duty allocated);
 * allocated STT rides in rawFields["stt"] (oracle detail["stt"],
 * cas_pdf.py:1229-1230), never in charges — STT is not a deductible
 * transfer expense, so folding it into charges understated taxable
 * gains. A printed CHARGES column (generic heuristic layouts only;
 * casparser rows have none) arrives as rawFields["printedCharges"]
 * and is routed the same way: stamp duty on a buy-like leg, STT on
 * a sell-like leg, and never added on top of a same-date allocated
 * stamp/STT row restating the same money. Cancelled legs carry the
 * oracle mapped event_type (TXN_MAP, cas_pdf.py:56-73), not the
 * raw casparser type.
 */
internal object MfCasStaged {

    /**
     * One side of a transaction the statement itself reverses
     * (cas_pdf.py:882-907 `_cancelled_event`, collected in
     * ParsedStatement.cancelled for cross-statement matching).
     * Legs ride out on ParseResult.cancelled (Model.kt) and
     * Pipeline matches them against stored rows; they are never
     * emitted as committable transactions.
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
        val mfIdentityHash: String? = null,
        val holderIdentityHash: String? = null,
    )

    /**
     * cas_pdf.py:56-73 TXN_MAP: raw casparser type -> oracle
     * event_type. Cancelled legs are recorded in this vocabulary
     * (cas_pdf.py:1044-1055 passes the staged mapped type), so a
     * cancelled PURCHASE_SIP/BONUS is a BUY leg and a cancelled
     * REDEMPTION a SELL leg, exactly as the oracle dedup key sees it.
     */
    private val TXN_MAP = mapOf(
        "PURCHASE" to "BUY",
        "PURCHASE_SIP" to "BUY",
        "REDEMPTION" to "SELL",
        "DIVIDEND_REINVEST" to "DIVIDEND_REINVEST",
        "DIVIDEND_PAYOUT" to "DIVIDEND",
        "SWITCH_IN" to "SWITCH_IN",
        "SWITCH_IN_MERGER" to "SWITCH_IN_MERGER",
        "SWITCH_OUT" to "SWITCH_OUT",
        "SWITCH_OUT_MERGER" to "TRANSFER_OUT",
        "SEGREGATION" to "SEGREGATION",
        "BONUS" to "BUY",
        "GIFT_IN" to "TRANSFER_IN",
        "GIFT_OUT" to "TRANSFER_OUT",
        "TRANSMISSION_IN" to "TRANSFER_IN",
        "TRANSMISSION_OUT" to "TRANSFER_OUT",
    )

    /**
     * cas_pdf.py:1083-1084: dropped before staging, so never in
     * the reversal/allocation pools. At emit, MISC (and a
     * figure-less UNKNOWN) is auto-excluded counted-skipped;
     * TDS and a figured UNKNOWN stay type=null review copies.
     */
    private val REVIEW_RAW = setOf("TDS_TAX", "MISC", "UNKNOWN")

    /** Buy-like legs stamp duty attaches to (cas_pdf.py:1157-1160). */
    private val BUY_LIKE_RAW = setOf(
        "PURCHASE", "PURCHASE_SIP", "BONUS", "DIVIDEND_REINVEST",
        "SWITCH_IN", "SWITCH_IN_MERGER",
    )

    /** Sell-like legs STT attaches to (cas_pdf.py:1157-1162). */
    private val SELL_LIKE_RAW = setOf("REDEMPTION", "SWITCH_OUT")

    data class EmitResult(
        val transactions: List<ParsedTransaction>,
        val warnings: List<String>,
        val skippedRows: Int,
        val cancelledLegs: List<CancelledLeg> = emptyList(),
    )

    /**
     * cas_pdf.py:190-209 `_allocate_proportional`: allocate [total]
     * across [weights] quantized to 0.01 (Python Decimal quantize
     * default ROUND_HALF_EVEN) with exact remainder conservation;
     * zero total / no weights -> all zero; zero weight sum -> equal
     * split; each share capped at the remaining total.
     */
    fun allocateProportional(
        total: BigDecimal,
        weights: List<BigDecimal>,
    ): List<BigDecimal> {
        val n = weights.size
        if (n == 0 || total.signum() <= 0) return List(n) { BigDecimal.ZERO }
        val weightSum = weights.fold(BigDecimal.ZERO) { acc, w -> acc.add(w) }
        val out = mutableListOf<BigDecimal>()
        var rem = total
        for ((idx, w) in weights.withIndex()) {
            if (idx == n - 1) {
                out += rem.setScale(2, RoundingMode.HALF_EVEN)
            } else {
                var share = if (weightSum.signum() > 0) {
                    total.multiply(w)
                        .divide(weightSum, 2, RoundingMode.HALF_EVEN)
                } else {
                    total.divide(BigDecimal(n), 2, RoundingMode.HALF_EVEN)
                }
                if (share > rem) share = rem
                out += share
                rem = rem.subtract(share)
            }
        }
        return out
    }

    private fun signedUnits(tx: ParsedTransaction): BigDecimal? =
        tx.rawFields["signedUnits"]?.let(::parseDecimal)
            ?: tx.quantity?.let { qty ->
                when (tx.type) {
                    TxType.REDEMPTION, TxType.SELL, TxType.SWITCH_OUT,
                    TxType.TRANSFER_OUT,
                    -> qty.negate()
                    else -> qty
                }
            }

    private fun signedAmount(tx: ParsedTransaction): BigDecimal? =
        tx.rawFields["signedAmount"]?.let(::parseDecimal) ?: tx.amount

    /**
     * cas_pdf.py:241-267 `_drop_reprinted_stamp_duty` (c9c4cd2),
     * KFintech only: a stamp-duty row equal to the row just before
     * it is a page-break reprint when its day has more duty rows
     * than rows that added units, so two equal purchases on one day
     * keep both of theirs. Equality mirrors casparser txn-dict
     * equality in Chavanni (date, description, signed amount/units,
     * NAV, printed balance, raw type): the content fingerprint
     * alone ignores the description and the amount's sign, so two
     * differently-worded duty rows would wrongly collapse.
     * sourceRow/warnings differ on a reprint and are not part of it.
     */
    private fun dropReprintedStampDuty(
        txns: List<ParsedTransaction>,
        warnings: MutableList<String>,
    ): Pair<List<ParsedTransaction>, Int> {
        fun isStamp(tx: ParsedTransaction): Boolean =
            tx.rawFields["mfRawType"] == "STAMP_DUTY_TAX"
        val surplus = mutableMapOf<LocalDate?, Int>()
        for (txn in txns) {
            if (isStamp(txn)) {
                surplus[txn.tradeDate] = (surplus[txn.tradeDate] ?: 0) + 1
            } else if ((signedUnits(txn)?.signum() ?: 0) > 0) {
                surplus[txn.tradeDate] = (surplus[txn.tradeDate] ?: 0) - 1
            }
        }
        // Decimal equality, not string equality: Chavanni compares
        // casparser txn dicts whose amount/units/balance are
        // Decimals, so "0.10" and "0.1" (or "1,000.00" reprinted as
        // "1000.0") are the same reprint. String comparison kept
        // both and doubled the fee.
        fun sameDecimal(a: String?, b: String?): Boolean {
            val av = a?.let(::parseDecimal)
            val bv = b?.let(::parseDecimal)
            return if (av == null || bv == null) {
                a == b
            } else {
                av.compareTo(bv) == 0
            }
        }
        fun samePrintedRow(a: ParsedTransaction, b: ParsedTransaction): Boolean =
            a.fingerprint() == b.fingerprint() &&
                a.rawType == b.rawType &&
                a.rawFields["mfRawType"] == b.rawFields["mfRawType"] &&
                sameDecimal(
                    a.rawFields["signedAmount"],
                    b.rawFields["signedAmount"],
                ) &&
                sameDecimal(
                    a.rawFields["signedUnits"],
                    b.rawFields["signedUnits"],
                ) &&
                sameDecimal(a.rawFields["balance"], b.rawFields["balance"])
        val kept = mutableListOf<ParsedTransaction>()
        var dropped = 0
        for (txn in txns) {
            if (isStamp(txn) && kept.isNotEmpty() &&
                samePrintedRow(kept.last(), txn) &&
                (surplus[txn.tradeDate] ?: 0) > 0
            ) {
                surplus[txn.tradeDate] = (surplus[txn.tradeDate] ?: 0) - 1
                dropped++
                continue
            }
            kept += txn
        }
        if (dropped > 0) {
            warnings += "$dropped reprinted KFintech stamp duty row(s) " +
                "counted once (page-break reprint); fees were not doubled"
        }
        return kept to dropped
    }

    /**
     * Reversal matching (cas_pdf.py:1018-1068) then stamp/STT
     * allocation (cas_pdf.py:1072-1101) then emit
     * (cas_pdf.py:1103-1155) for one scheme block's buffer.
     * [dropReprintedStampDuty] is the KFintech-only reprint dedup
     * cas_pdf.py:1056-1057 applies before allocation.
     */
    fun emit(
        inputBuffer: List<ParsedTransaction>,
        dropReprintedStampDuty: Boolean = false,
    ): EmitResult {
        val warnings = mutableListOf<String>()
        var skipped = 0
        val buffer = if (dropReprintedStampDuty) {
            val (kept, dropped) =
                dropReprintedStampDuty(inputBuffer, warnings)
            skipped += dropped
            kept
        } else {
            inputBuffer
        }
        val cancelled = mutableSetOf<Int>()
        val cancelledLegs = mutableListOf<CancelledLeg>()
        fun cancelledLeg(tx: ParsedTransaction, eventType: String) {
            // cas_pdf.py:1044-1055 both legs, abs quantity/amount.
            cancelledLegs += CancelledLeg(
                accountKey = listOfNotNull(
                    tx.rawFields["amc"],
                    tx.rawFields["mfIdentityHash"]
                        ?: tx.instrument.folioMasked,
                ).joinToString(":"),
                instrumentKey = tx.instrument.isin
                    ?: tx.instrument.name ?: "unknown",
                eventType = eventType,
                tradeDate = tx.tradeDate,
                quantity = (signedUnits(tx)?.abs() ?: BigDecimal.ZERO),
                amount = (signedAmount(tx)?.abs() ?: BigDecimal.ZERO),
                folioMasked = tx.instrument.folioMasked
                    ?: tx.accountMasked,
                panMasked = tx.panMasked,
                mfIdentityHash = tx.rawFields["mfIdentityHash"],
                holderIdentityHash = tx.rawFields["holderIdentityHash"],
            )
        }
        val allocatedTax = mutableSetOf<Int>()
        // cas_pdf.py:993-995 stamp_by_date / stt_by_date accumulators.
        val stampByDate = mutableMapOf<LocalDate, BigDecimal>()
        val sttByDate = mutableMapOf<LocalDate, BigDecimal>()
        val stampRows = mutableListOf<Int>()
        val sttRows = mutableListOf<Int>()
        val txWarnings = mutableMapOf<Int, MutableList<String>>()

        for ((i, tx) in buffer.withIndex()) {
            val raw = tx.rawFields["mfRawType"]
            val date = tx.tradeDate
            // cas_pdf.py:1006-1011 tax rows never stage as trades.
            if (raw == "STAMP_DUTY_TAX") {
                stampRows += i
                if (date != null) {
                    stampByDate[date] = (stampByDate[date] ?: BigDecimal.ZERO)
                        .add(signedAmount(tx)?.abs() ?: BigDecimal.ZERO)
                }
                continue
            }
            if (raw == "STT_TAX") {
                sttRows += i
                if (date != null) {
                    sttByDate[date] = (sttByDate[date] ?: BigDecimal.ZERO)
                        .add(signedAmount(tx)?.abs() ?: BigDecimal.ZERO)
                }
                continue
            }
            // cas_pdf.py:1083-1084 TDS/MISC/UNKNOWN never stage:
            // they cannot act as a reversal, however flagged, and
            // (pool guard below) cannot be the leg a reversal
            // cancels. MISC/figure-less UNKNOWN are auto-excluded
            // at emit; TDS/figured UNKNOWN emit as review copies.
            if (raw in REVIEW_RAW) continue
            // cas_pdf.py:1018-1023 reversal: raw REVERSAL, or a
            // buy-like leg (BUY/DIVIDEND_REINVEST/SWITCH_IN/
            // SWITCH_IN_MERGER) with negative signed units. The
            // flag is set in Cas.kt classifyCas after sign-fix, so
            // a sign-flipped purchase lands here too
            // (mfcentral_cas.py:1003-1012 sign-fix keeps PURCHASE).
            if (tx.rawFields["mfReversal"] != "true") continue
            val revUnits = signedUnits(tx) ?: BigDecimal.ZERO
            val revAmount = signedAmount(tx)?.abs() ?: BigDecimal.ZERO
            if (revUnits.signum() == 0 && revAmount.signum() == 0) {
                // cas_pdf.py:1024-1026 rejected instalment, no figures.
                cancelled += i
                skipped++
                continue
            }
            // cas_pdf.py:1027-1042 search staged backwards for the
            // exact opposite leg: prev_units == -signed_units and
            // amounts equal (or prev BONUS with zero reversal amount).
            var matched: Int? = null
            for (j in i - 1 downTo 0) {
                if (j in cancelled || j in stampRows || j in sttRows) continue
                val prev = buffer[j]
                // Review rows are not in the oracle's staged pool,
                // even if a caller typed one (legacy TDS CHARGE):
                // a reversal must skip past it to a real leg or
                // stay unmatched, never cancel/emit it as a leg.
                if (prev.rawFields["mfRawType"] in REVIEW_RAW) continue
                if (prev.type == null) continue
                val prevUnits = signedUnits(prev) ?: continue
                val prevAmount = signedAmount(prev)?.abs() ?: BigDecimal.ZERO
                if (prevUnits.compareTo(revUnits.negate()) == 0 &&
                    (prevAmount.compareTo(revAmount) == 0 ||
                        (prev.rawFields["mfRawType"] == "BONUS" &&
                            revAmount.signum() == 0))
                ) {
                    matched = j
                    break
                }
            }
            if (matched != null) {
                // cas_pdf.py:1044-1055 both legs cancelled, neither
                // emitted as a taxable trade; both recorded as
                // cancelled legs for cross-statement matching.
                cancelled += matched
                cancelled += i
                skipped += 2
                if (revUnits.signum() != 0) {
                    val undone = buffer[matched]
                    // cas_pdf.py:1044-1055: the undone leg carries
                    // its staged mapped type (TXN_MAP); an unmatched
                    // reversal staged earlier carries TRANSFER_IN/OUT
                    // (cas_pdf.py:1125-1130). Review rows never
                    // reach here (pool guard above), so a leg's
                    // eventType is always oracle vocabulary.
                    val undoneRaw = undone.rawFields["mfRawType"]
                    cancelledLeg(
                        undone,
                        TXN_MAP[undoneRaw]
                            ?: if (undoneRaw == "REVERSAL") {
                                undone.type?.name ?: "UNKNOWN"
                            } else {
                                undoneRaw ?: "UNKNOWN"
                            },
                    )
                    cancelledLeg(
                        tx,
                        if (revUnits.signum() < 0) {
                            "TRANSFER_OUT"
                        } else {
                            "TRANSFER_IN"
                        },
                    )
                }
                warnings += "Matched and cancelled $raw on ${tx.tradeDate} " +
                    "in folio ${tx.instrument.folioMasked ?: "unknown"}; " +
                    "both legs removed, not a taxable opposite trade"
            } else if (revUnits.signum() == 0) {
                // cas_pdf.py:1146-1151 zero-unit cash-only reversal.
                cancelled += i
                skipped++
                warnings += "Skipped zero-unit cash-only reversal " +
                    "(${signedAmount(tx)}) on ${tx.tradeDate} in folio " +
                    "${tx.instrument.folioMasked ?: "unknown"}"
            } else {
                // cas_pdf.py:1056-1067 unmatched reversal stages as a
                // non-taxable transfer by signed units. Oracle puts
                // this in the statement warnings; Homefolio also
                // flags the row itself for review sorting.
                val unmatchedWarning =
                    "Unmatched $raw ($revUnits units) on ${tx.tradeDate} " +
                        "in folio ${tx.instrument.folioMasked ?: "unknown"} " +
                        "recorded as non-taxable ${tx.type} - verify in review"
                warnings += unmatchedWarning
                txWarnings.getOrPut(i) { mutableListOf() } +=
                    unmatchedWarning
            }
        }

        // cas_pdf.py:1072-1101 group active legs by date; stamp duty
        // to buy-like legs, STT to sell-like legs, proportional to
        // |amount| via allocateProportional.
        val chargeKinds = mutableMapOf<Int, MutableMap<String, BigDecimal>>()
        fun allocate(
            byDate: Map<LocalDate, BigDecimal>,
            taxRows: List<Int>,
            eligibleRaw: Set<String>,
            kind: String,
        ) {
            for ((date, total) in byDate) {
                if (total.signum() <= 0) continue
                val idxs = buffer.indices.filter { idx ->
                    idx !in cancelled && idx !in stampRows && idx !in sttRows &&
                        // Round 4: an unmatched reversal stages in
                        // Chavanni as TRANSFER_IN/OUT with raw type
                        // REVERSAL (cas_pdf.py:1056-1067), never as a
                        // buy/sell leg, so it is not allocation-
                        // eligible even though its Homefolio raw type
                        // still names the original purchase/switch.
                        buffer[idx].rawFields["mfReversal"] != "true" &&
                        buffer[idx].rawFields["mfRawType"] !in REVIEW_RAW &&
                        buffer[idx].tradeDate == date &&
                        buffer[idx].rawFields["mfRawType"] in eligibleRaw &&
                        // cas_pdf.py:1078-1079 zero-unit legs excluded
                        // (DIVIDEND excepted, never eligible here).
                        (signedUnits(buffer[idx])?.signum() ?: 0) != 0
                }
                if (idxs.isEmpty()) {
                    // cas_pdf.py:1155-1180 allocates over active
                    // legs only: tax printed for a leg the
                    // statement itself cancelled (purchase +
                    // rejection pair) is consumed by that
                    // cancelled leg and never emitted standalone.
                    // Only a tax row with no eligible leg at all
                    // stays visible as a standalone charge
                    // (documented divergence, file header).
                    val cancelledLeg = buffer.indices.any { idx ->
                        idx in cancelled &&
                            buffer[idx].tradeDate == date &&
                            buffer[idx].rawFields["mfRawType"] in
                            eligibleRaw &&
                            (signedUnits(buffer[idx])?.signum()
                                ?: 0) != 0
                    }
                    if (cancelledLeg) {
                        allocatedTax += taxRows.filter {
                            buffer[it].tradeDate == date
                        }
                    }
                    continue
                }
                val weights = idxs.map {
                    signedAmount(buffer[it])?.abs() ?: BigDecimal.ZERO
                }
                val shares = allocateProportional(total, weights)
                for ((idx, share) in idxs.zip(shares)) {
                    if (share.signum() > 0) {
                        // cas_pdf.py:1201 fees = stamp allocation
                        // only; STT goes to detail["stt"]
                        // (cas_pdf.py:1229-1230), here rawFields.
                        // Folding STT into charges made it a
                        // deductible transfer expense downstream.
                        val kinds = chargeKinds.getOrPut(idx) { mutableMapOf() }
                        kinds[kind] = (kinds[kind] ?: BigDecimal.ZERO).add(share)
                    }
                }
                // Tax rows for this date are consumed by allocation.
                allocatedTax += taxRows.filter { buffer[it].tradeDate == date }
            }
        }
        allocate(
            stampByDate, stampRows,
            // cas_pdf.py:56-73 TXN_MAP BONUS -> BUY, so a bonus leg is
            // stamp-duty eligible like any other buy leg
            // (cas_pdf.py:1074-1079).
            BUY_LIKE_RAW,
            "stampDuty",
        )
        allocate(
            sttByDate, sttRows,
            SELL_LIKE_RAW,
            "stt",
        )

        val emitted = mutableListOf<ParsedTransaction>()
        var adminSkipped = 0
        for ((i, tx) in buffer.withIndex()) {
            if (i in cancelled || i in allocatedTax) continue
            var out = tx
            val raw = out.rawFields["mfRawType"]
            // cas_pdf.py:1083-1084: MISC is dropped before
            // staging in the oracle. Administrative rows (address
            // updated from KRA, registration of nominee, bare
            // cancelled, KYC/mandate changes) are not trades:
            // auto-exclude them counted-skipped here, in
            // the one emit every CAS path shares, so they can
            // never surface as type=null NeedsReview rows blocking
            // the import. A figure-less UNKNOWN (explicit zero
            // units, no amount) is the same non-event; UNKNOWN
            // with figures stays review below.
            val figurelessUnknown = raw == "UNKNOWN" &&
                (signedUnits(out)?.signum() ?: 0) == 0 &&
                (signedAmount(out)?.signum() ?: 0) == 0
            if (raw == "MISC" || figurelessUnknown) {
                adminSkipped++
                skipped++
                continue
            }
            // Allocated stamp/STT for this leg. On a merged-scheme
            // re-emit the tax rows are already consumed, so a prior
            // emit's rawFields are the allocation of record; taking
            // them (instead of re-adding) keeps emit idempotent.
            val kinds = chargeKinds[i]?.toMutableMap() ?: mutableMapOf()
            for (kind in listOf("stampDuty", "stt")) {
                if (kind !in kinds) {
                    out.rawFields[kind]?.let(::parseDecimal)
                        ?.takeIf { it.signum() > 0 }
                        ?.let { kinds[kind] = it }
                }
            }
            var stampDuty = kinds["stampDuty"]
            var stt = kinds["stt"]
            // Printed CHARGES column (generic layouts): the same
            // money a same-date stamp/STT row restates, so it must
            // never add on top of an allocation (double-counted
            // stamp), and on a sell leg it is STT, which must never
            // re-fold into charges/fees. With no allocation it is
            // the only evidence and routes by leg kind, exactly
            // where the oracle puts allocated tax.
            val printedCharges = out.rawFields["printedCharges"]
                ?.let(::parseDecimal)?.abs()
            if (printedCharges != null && printedCharges.signum() > 0) {
                when {
                    raw in BUY_LIKE_RAW && stampDuty == null ->
                        stampDuty = printedCharges
                    raw in BUY_LIKE_RAW -> {
                        if (stampDuty!!.compareTo(printedCharges) != 0) {
                            txWarnings.getOrPut(i) { mutableListOf() } +=
                                "Printed charges column $printedCharges " +
                                "differs from allocated stamp duty " +
                                "$stampDuty on ${tx.tradeDate}; counted " +
                                "once as stamp duty - verify in review"
                        }
                    }
                    raw in SELL_LIKE_RAW && stt == null ->
                        stt = printedCharges
                    raw in SELL_LIKE_RAW -> {
                        if (stt!!.compareTo(printedCharges) != 0) {
                            txWarnings.getOrPut(i) { mutableListOf() } +=
                                "Printed charges column $printedCharges " +
                                "differs from allocated STT $stt on " +
                                "${tx.tradeDate}; counted once as STT, " +
                                "not folded into charges - verify " +
                                "in review"
                        }
                    }
                    else -> txWarnings.getOrPut(i) { mutableListOf() } +=
                        "Printed charges column $printedCharges on a " +
                        "non-buy/sell row ${tx.tradeDate} kept in " +
                        "review fields only, not folded into charges " +
                        "- verify in review"
                }
            }
            val taxFields = buildMap {
                stampDuty?.takeIf { it.signum() > 0 }
                    ?.let { put("stampDuty", it.toPlainString()) }
                stt?.takeIf { it.signum() > 0 }
                    ?.let { put("stt", it.toPlainString()) }
            }
            out = out.copy(
                // Oracle fees default to Decimal 0 for every emitted
                // event (cas_pdf.py:1201): committable rows carry
                // charges=stamp duty or 0, never null. Review rows
                // and standalone unallocated tax rows are not oracle
                // events; their charges stay null (amount is the
                // figure under review).
                charges = if (raw in REVIEW_RAW ||
                    raw == "STAMP_DUTY_TAX" || raw == "STT_TAX"
                ) {
                    null
                } else {
                    stampDuty ?: BigDecimal.ZERO
                },
                rawFields = out.rawFields + taxFields,
            )
            if ((i in stampRows || i in sttRows) && i !in allocatedTax) {
                // Divergence (see file header): Chavanni drops an
                // unallocated tax row; Homefolio keeps it visible.
                val label = if (i in stampRows) "Stamp duty" else "STT"
                val leg = if (i in stampRows) "purchase" else "redemption"
                txWarnings.getOrPut(i) { mutableListOf() } +=
                    "$label on ${tx.tradeDate} has no same-date $leg leg " +
                    "in this scheme to allocate to; kept as a standalone " +
                    "charge - verify in review"
                out = out.copy(confidence = minOf(out.confidence, 0.65))
            }
            txWarnings[i]?.let { extra ->
                out = out.copy(warnings = (out.warnings + extra).distinct())
            }
            // cas_pdf.py:1125-1135 emit drops a negative dividend
            // payout and a zero-amount zero-unit dividend. Homefolio
            // keeps a non-committable review copy (type=null,
            // emitDropped=true) instead of dropping silently; the
            // mapper routes type=null to NeedsReview, never a trade.
            val outSignedAmount = signedAmount(out)
            val outSignedUnits = signedUnits(out)
            if (out.rawFields["mfRawType"] == "DIVIDEND_PAYOUT" &&
                ((outSignedAmount?.signum() ?: 0) < 0 ||
                    ((outSignedAmount?.signum() ?: 0) == 0 &&
                        (outSignedUnits?.signum() ?: 0) == 0))
            ) {
                out = out.copy(
                    type = null,
                    charges = null,
                    confidence = minOf(out.confidence, 0.6),
                    warnings = (out.warnings +
                        if ((outSignedAmount?.signum() ?: 0) < 0) {
                            "Negative dividend payout dropped at emit " +
                                "(cas_pdf.py); review copy only, " +
                                "not committable"
                        } else {
                            "Zero-amount zero-unit dividend dropped " +
                                "at emit (cas_pdf.py); review copy " +
                                "only, not committable"
                        }).distinct(),
                    rawFields = out.rawFields + ("emitDropped" to "true"),
                )
            }
            // Round 4: cas_pdf.py:1136-1151 emit drops a zero-unit
            // non-dividend leg. Homefolio keeps an explicit-zero
            // row for review instead of dropping, but never as a
            // confident typed trade: a zero-unit bonus/switch/
            // gift/redemption row has no quantity to commit.
            // (Dash/null units stay typed: quantity unknown is a
            // model distinction Chavanni's _dec collapses to 0.)
            val outUnits = signedUnits(out)
            if (out.type != null &&
                outUnits != null && outUnits.signum() == 0 &&
                out.rawFields["mfRawType"] != "DIVIDEND_PAYOUT" &&
                out.rawFields["mfRawType"] != "STAMP_DUTY_TAX" &&
                out.rawFields["mfRawType"] != "STT_TAX" &&
                out.rawFields["mfRawType"] !in REVIEW_RAW
            ) {
                out = out.copy(
                    type = null,
                    charges = null,
                    confidence = minOf(out.confidence, 0.6),
                    warnings = (out.warnings +
                        "Row moves no units (zero quantity); " +
                        "classify manually in review").distinct(),
                    rawFields = out.rawFields + ("emitDropped" to "true"),
                )
            }
            // cas_pdf.py:1083-1084 remaining review rows (TDS,
            // figured UNKNOWN; MISC/figure-less UNKNOWN were
            // auto-excluded above): visible, never committable.
            // Forced here so no caller path (port, generic, merged
            // re-emit) can leak a typed TDS/UNKNOWN trade or
            // charge into dedup/commit.
            if (raw in REVIEW_RAW) {
                out = out.copy(
                    type = null,
                    charges = null,
                    confidence = minOf(out.confidence, 0.65),
                    warnings = (out.warnings +
                        if (raw == "TDS_TAX") {
                            "TDS withheld is a tax credit, not an " +
                                "expense; review copy only, not " +
                                "committable as a charge"
                        } else {
                            "Row is not a staged trade (oracle drops " +
                                "$raw); review copy only, not committable"
                        }).distinct(),
                )
            }
            emitted += out
        }
        if (adminSkipped > 0) {
            warnings += "$adminSkipped administrative row(s) skipped " +
                "(address/nominee/KYC/cancelled-type entries, not " +
                "recorded as trades)"
        }
        return EmitResult(emitted, warnings, skipped, cancelledLegs)
    }
}

/**
 * cas_pdf.py:147-187 `_merge_scheme_rows`, transliterated to the
 * Homefolio holding model. Chavanni merges scheme rows inside one
 * folio by ISIN before emitting: open/close/close_calculated are
 * abs-summed, valuation value is summed (either side), valuation
 * cost is summed only when BOTH sides carry a real total cost
 * (_real_total_cost: zero is none) and dropped otherwise, and
 * transactions are concatenated (the caller re-runs the staged emit
 * over the merged scheme's transactions). Rows without an ISIN are
 * never merged; the first row's identity fields win.
 *
 * Homefolio mapping: one scheme block yields a closing (or
 * summary-opening) holding plus, when transactions were emitted, a
 * distinct opening holding. Merging therefore groups by
 * (AMC, folio identity hash, folio mask, ISIN, PAN mask, PAN
 * identity hash, holdingKind) — the same ISIN/folio number under
 * another AMC or another holder is a different account
 * (cas_pdf.py:976) and must never sum — so an opening lot never sums into
 * its own closing snapshot and a summary snapshot never sums into a
 * detailed closing balance. Exact duplicate blocks are removed by
 * the caller first (a repeated folio page in extracted text is not
 * a split scheme row in casparser's output). Returns the merged
 * holdings and how many rows were folded away.
 */
internal fun mergeMfSchemeHoldings(
    holdings: List<ParsedHolding>,
): Pair<List<ParsedHolding>, Int> {
    val merged = mutableListOf<ParsedHolding>()
    val pos = mutableMapOf<List<String?>, Int>()
    var folded = 0
    fun realCost(holding: ParsedHolding): BigDecimal? {
        val raw = holding.rawFields["costValue"]?.let(::parseDecimal)
            ?: holding.averageCost?.let { avg ->
                holding.quantity?.let { qty -> avg.multiply(qty) }
            }
        val cost = raw?.abs() ?: return null
        return if (cost.signum() > 0) cost else null
    }
    fun sumRaw(
        a: ParsedHolding,
        b: ParsedHolding,
        key: String,
    ): String? {
        val av = a.rawFields[key]?.let(::parseDecimal)
        val bv = b.rawFields[key]?.let(::parseDecimal)
        if (av == null && bv == null) return null
        return ((av?.abs() ?: BigDecimal.ZERO) +
            (bv?.abs() ?: BigDecimal.ZERO)).toPlainString()
    }
    for (holding in holdings) {
        val isin = holding.instrument.isin?.trim()?.uppercase()
        val folio = holding.instrument.folioMasked
        if (isin.isNullOrEmpty() || folio == null) {
            merged += holding
            continue
        }
        val key = listOf(
            canonicalAmcKey(holding.rawFields["amc"]),
            holding.rawFields["mfIdentityHash"],
            folio, isin, holding.panMasked,
            holding.rawFields["holderIdentityHash"],
            holding.rawFields["holdingKind"] ?: "closing",
        )
        val at = pos[key]
        if (at == null) {
            pos[key] = merged.size
            merged += holding
            continue
        }
        folded++
        val prev = merged[at]
        // open/close/close_calculated: abs-sum when either is present.
        val qty = if (prev.quantity == null && holding.quantity == null) {
            null
        } else {
            (prev.quantity?.abs() ?: BigDecimal.ZERO) +
                (holding.quantity?.abs() ?: BigDecimal.ZERO)
        }
        // valuation.value: sum when either side present.
        val value = if (prev.currentValue == null &&
            holding.currentValue == null
        ) {
            null
        } else {
            (prev.currentValue?.abs() ?: BigDecimal.ZERO) +
                (holding.currentValue?.abs() ?: BigDecimal.ZERO)
        }
        // valuation.cost: sum only when both real, else dropped.
        val costPrev = realCost(prev)
        val costNew = realCost(holding)
        val cost = if (costPrev != null && costNew != null) {
            costPrev + costNew
        } else {
            null
        }
        val raw = prev.rawFields.toMutableMap()
        for (field in listOf(
            "openingUnits", "closingUnits", "computedBalance",
        )) {
            sumRaw(prev, holding, field)?.let { raw[field] = it }
                ?: raw.remove(field)
        }
        if (cost != null) {
            raw["costValue"] = cost.toPlainString()
            raw["costKnown"] = "true"
        } else {
            raw.remove("costValue")
            raw["costKnown"] = "false"
        }
        merged[at] = prev.copy(
            quantity = qty,
            currentValue = value,
            // First row's NAV wins (valuation.nav is untouched by
            // _merge_scheme_rows); average cost follows merged cost.
            averageCost = if (cost != null && qty != null &&
                qty.signum() > 0
            ) {
                cost.divide(qty, 4, RoundingMode.HALF_UP)
            } else if (cost == null &&
                (prev.rawFields["costValue"] != null ||
                    holding.rawFields["costValue"] != null)
            ) {
                null
            } else {
                prev.averageCost
            },
            confidence = minOf(prev.confidence, holding.confidence),
            warnings = (prev.warnings + holding.warnings +
                "Split scheme rows for $isin in this folio combined " +
                "(units/value summed; cost kept only when both rows " +
                "stated it) - verify in review").distinct(),
            rawFields = sanitizeRawFields(raw),
        )
    }
    return merged to folded
}

/** Internal staged leg -> public ParseResult.cancelled leg. */
internal fun MfCasStaged.CancelledLeg.toModel(): CancelledLeg =
    CancelledLeg(
        accountKey = accountKey,
        instrumentKey = instrumentKey,
        eventType = eventType,
        tradeDate = tradeDate,
        quantity = quantity,
        amount = amount,
        folioMasked = folioMasked,
        panMasked = panMasked,
        mfIdentityHash = mfIdentityHash,
        holderIdentityHash = holderIdentityHash,
    )
