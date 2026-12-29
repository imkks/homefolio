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
 *    silently dropped (cas_pdf.py:1083-1101 drops it);
 *  - TDS / unknown / MISC rows are not silently dropped
 *    (cas_pdf.py:1010-1011): TDS stays a CHARGE, unknown stays a
 *    type=null review row.
 */
internal object MfCasStaged {

    data class EmitResult(
        val transactions: List<ParsedTransaction>,
        val warnings: List<String>,
        val skippedRows: Int,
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
        fun samePrintedRow(a: ParsedTransaction, b: ParsedTransaction): Boolean =
            a.fingerprint() == b.fingerprint() &&
                a.rawType == b.rawType &&
                a.rawFields["mfRawType"] == b.rawFields["mfRawType"] &&
                a.rawFields["signedAmount"] == b.rawFields["signedAmount"] &&
                a.rawFields["signedUnits"] == b.rawFields["signedUnits"] &&
                a.rawFields["balance"] == b.rawFields["balance"]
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
                // emitted as a taxable trade.
                cancelled += matched
                cancelled += i
                skipped += 2
                warnings += "Matched and cancelled $raw on ${tx.tradeDate} " +
                    "in folio ${tx.instrument.folioMasked ?: "unknown"} " +
                    "(${tx.instrument.name ?: tx.instrument.isin ?: "scheme"}); " +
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
                // non-taxable transfer by signed units.
                txWarnings.getOrPut(i) { mutableListOf() } +=
                    "Unmatched $raw ($revUnits units) on ${tx.tradeDate} " +
                    "in folio ${tx.instrument.folioMasked ?: "unknown"} " +
                    "recorded as non-taxable ${tx.type} - verify in review"
            }
        }

        // cas_pdf.py:1072-1101 group active legs by date; stamp duty
        // to buy-like legs, STT to sell-like legs, proportional to
        // |amount| via allocateProportional.
        val chargesAdd = mutableMapOf<Int, BigDecimal>()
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
                        buffer[idx].tradeDate == date &&
                        buffer[idx].rawFields["mfRawType"] in eligibleRaw &&
                        // cas_pdf.py:1078-1079 zero-unit legs excluded
                        // (DIVIDEND excepted, never eligible here).
                        (signedUnits(buffer[idx])?.signum() ?: 0) != 0
                }
                if (idxs.isEmpty()) continue
                val weights = idxs.map {
                    signedAmount(buffer[it])?.abs() ?: BigDecimal.ZERO
                }
                val shares = allocateProportional(total, weights)
                for ((idx, share) in idxs.zip(shares)) {
                    if (share.signum() > 0) {
                        chargesAdd[idx] =
                            (chargesAdd[idx] ?: BigDecimal.ZERO).add(share)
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
            setOf(
                "PURCHASE", "PURCHASE_SIP", "BONUS", "DIVIDEND_REINVEST",
                "SWITCH_IN", "SWITCH_IN_MERGER",
            ),
            "stampDuty",
        )
        allocate(
            sttByDate, sttRows,
            setOf("REDEMPTION", "SWITCH_OUT"),
            "stt",
        )

        val emitted = mutableListOf<ParsedTransaction>()
        for ((i, tx) in buffer.withIndex()) {
            if (i in cancelled || i in allocatedTax) continue
            var out = tx
            val add = chargesAdd[i]
            if (add != null && add.signum() > 0) {
                out = out.copy(
                    charges = (out.charges ?: BigDecimal.ZERO).add(add),
                    rawFields = out.rawFields +
                        (chargeKinds[i]?.mapValues { it.value.toPlainString() }
                            ?: emptyMap()),
                )
            }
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
                out.rawFields["mfRawType"] !in setOf(
                    "DIVIDEND_PAYOUT", "STAMP_DUTY_TAX", "STT_TAX",
                    "TDS_TAX", "MISC", "UNKNOWN",
                )
            ) {
                out = out.copy(
                    type = null,
                    confidence = minOf(out.confidence, 0.6),
                    warnings = (out.warnings +
                        "Row moves no units (zero quantity); " +
                        "classify manually in review").distinct(),
                )
            }
            emitted += out
        }
        return EmitResult(emitted, warnings, skipped)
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
 * (folio, ISIN, PAN, holdingKind) so an opening lot never sums into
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
            folio, isin, holding.panMasked,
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
