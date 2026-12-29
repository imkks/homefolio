package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.LocalDate

/**
 * Import parser for `casparser -o json` output (`CASData`: `folios[]`,
 * `statement_period`, `investor_info`, `cas_type`, `file_type`,
 * `parse_warnings`).
 *
 * Mirrors the JSON fallback path used by `cas-portfolio-analyzer`
 * (`docs/js/parser.js:341-374`, `cli/cas_analyzer/model.py:32-61`)
 * while preserving Homefolio's strict invariants:
 *  - `BigDecimal` everywhere; unknown is `null`, never `0`.
 *  - Raw PANs and folio numbers are masked immediately via [maskPan] /
 *    [maskAccountRef] and every free-text string is passed through
 *    [maskPansInText].
 *  - Scheme transactions run through [MfCasStaged.emit] so reversal
 *    cancellation, KFintech stamp-duty reprint dedup, and proportional
 *    stamp-duty/STT allocation behave identically to PDF CAS imports.
 */
object CasparserJsonParser {

    private const val MAX_BYTES = 25 * 1024 * 1024
    private const val HEAD_SCAN_BYTES = 8 * 1024

    private val BUY_LIKE_RAW = setOf(
        "PURCHASE", "PURCHASE_SIP", "DIVIDEND_REINVEST",
        "SWITCH_IN", "SWITCH_IN_MERGER",
    )

    fun looksLikeCasparserJson(bytes: ByteArray): Boolean {
        val head = bytes.copyOfRange(0, minOf(bytes.size, HEAD_SCAN_BYTES))
            .toString(Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .trimStart()
        return head.startsWith("{") &&
            "\"folios\"" in head &&
            "\"statement-v1\"" !in head
    }

    fun parse(bytes: ByteArray): ParseResult {
        if (bytes.size > MAX_BYTES) {
            throw StatementValidationException(
                "casparser JSON is too large (${bytes.size} bytes, limit $MAX_BYTES).",
            )
        }
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw StatementValidationException("casparser JSON is not valid UTF-8 text.")
        }
        val root = MiniJson.parse(text.removePrefix("\uFEFF")) as? Map<*, *>
            ?: throw StatementValidationException("casparser JSON root must be an object.")
        val folios = root["folios"] as? List<*>
            ?: throw StatementValidationException(
                "casparser JSON is missing a 'folios' array.",
            )

        val fileType = str(root["file_type"])?.uppercase()
        val source = when (fileType) {
            "KFINTECH" -> SourceKind.KFINTECH_CAS
            "MFCENTRAL" -> SourceKind.MFCENTRAL_CAS
            else -> SourceKind.CAMS_CAS
        }

        val periodMap = root["statement_period"] as? Map<*, *>
        val periodStart = parseDate(periodMap?.get("from"))
        val periodEnd = parseDate(periodMap?.get("to"))

        val investorMap = root["investor_info"] as? Map<*, *>
        var panMasked = maskPan(str(investorMap?.get("pan")))

        val warnings = mutableListOf<String>()
        (root["parse_warnings"] as? List<*>)?.forEach { item ->
            str(item)?.takeIf { it.isNotBlank() }?.let { warnings += maskPansInText(it) }
        }

        val holdings = mutableListOf<ParsedHolding>()
        val transactions = mutableListOf<ParsedTransaction>()
        var skippedRows = 0
        var txRowNum = 0

        for ((fIdx, rawFolio) in folios.withIndex()) {
            val folioMap = rawFolio as? Map<*, *> ?: continue
            val folioRaw = str(folioMap["folio"])
            val folioMasked = maskAccountRef(folioRaw)
            val amc = str(folioMap["amc"])?.let(::maskPansInText)
            val folioPan = maskPan(str(folioMap["PAN"]))
            if (panMasked == null && folioPan != null) panMasked = folioPan
            val holderPan = folioPan ?: panMasked

            val schemes = folioMap["schemes"] as? List<*> ?: continue
            for ((sIdx, rawScheme) in schemes.withIndex()) {
                val schemeMap = rawScheme as? Map<*, *> ?: continue
                val schemeName = str(schemeMap["scheme"])?.let(::maskPansInText)
                val isinRaw = str(schemeMap["isin"])?.uppercase()
                val isin = isinRaw?.takeIf { it.isNotEmpty() }
                val amfi = str(schemeMap["amfi"])
                val rta = str(schemeMap["rta"])?.uppercase()
                val advisor = str(schemeMap["advisor"])?.let(::maskPansInText)

                val schemeWarnings = mutableListOf<String>()
                if (isin != null && !isinCheckDigitValid(isin)) {
                    schemeWarnings += "ISIN $isin failed ISO 6166 check digit; verify in review"
                }

                val instrument = InstrumentRef(
                    isin = isin,
                    name = schemeName,
                    folioMasked = folioMasked,
                )

                val closeUnits = decimal(schemeMap["close"])
                val valMap = schemeMap["valuation"] as? Map<*, *>
                val valDate = parseDate(valMap?.get("date")) ?: periodEnd
                val valNav = decimal(valMap?.get("nav"))
                val valCost = decimal(valMap?.get("cost"))
                val valValue = decimal(valMap?.get("value"))

                if (closeUnits != null && closeUnits.signum() > 0) {
                    val avgCost = if (valCost != null && closeUnits.signum() > 0) {
                        valCost.divide(closeUnits, 4, RoundingMode.HALF_UP)
                    } else {
                        null
                    }
                    val holdingRaw = buildMap<String, String> {
                        put("holdingKind", "closing")
                        amfi?.let { put("amfiCode", it) }
                        amc?.let { put("amc", it) }
                        rta?.let { put("rta", it) }
                        advisor?.let { put("advisor", it) }
                        valCost?.let { put("costValue", it.toPlainString()) }
                    }
                    holdings += ParsedHolding(
                        source = source,
                        sourceRow = (fIdx + 1) * 1000 + sIdx + 1,
                        instrument = instrument,
                        quantity = closeUnits,
                        averageCost = avgCost,
                        price = valNav,
                        currentValue = valValue,
                        asOfDate = valDate,
                        accountMasked = folioMasked,
                        panMasked = holderPan,
                        confidence = if (isin != null) 1.0 else 0.85,
                        warnings = schemeWarnings,
                        rawFields = holdingRaw,
                    )
                }

                val rawTxns = schemeMap["transactions"] as? List<*> ?: emptyList<Any?>()
                val staged = mutableListOf<ParsedTransaction>()
                for (rawTx in rawTxns) {
                    val txMap = rawTx as? Map<*, *> ?: continue
                    txRowNum++
                    val txWarnings = mutableListOf<String>()
                    val date = parseDate(txMap["date"])
                    if (date == null && txMap["date"] != null) {
                        txWarnings += "Unparseable transaction date '${maskPansInText(txMap["date"].toString())}'"
                    }
                    val desc = str(txMap["description"])?.let(::maskPansInText)
                    val signedAmt = decimal(txMap["amount"])
                    val signedQty = decimal(txMap["units"])
                    val nav = decimal(txMap["nav"])
                    val balance = decimal(txMap["balance"])
                    val navDerived = txMap["nav_derived"] == true
                    if (navDerived) {
                        txWarnings += "NAV was derived by casparser (amount / units), not printed on the statement; verify in review"
                    }
                    val rawType = str(txMap["type"])?.uppercase() ?: "UNKNOWN"
                    val mappedType = mapCasparserType(rawType, signedQty, txWarnings)
                    val isReversal = rawType == "REVERSAL" ||
                        (rawType in BUY_LIKE_RAW && (signedQty?.signum() ?: 0) < 0)

                    val rawFields = buildMap<String, String> {
                        put("mfRawType", rawType)
                        if (isReversal) put("mfReversal", "true")
                        signedAmt?.let { put("signedAmount", it.toPlainString()) }
                        signedQty?.let { put("signedUnits", it.toPlainString()) }
                        balance?.let { put("balance", it.toPlainString()) }
                        amfi?.let { put("amfiCode", it) }
                        rta?.let { put("rta", it) }
                        if (navDerived) put("navDerived", "true")
                    }

                    staged += ParsedTransaction(
                        source = source,
                        sourceRow = txRowNum,
                        instrument = instrument,
                        type = mappedType,
                        rawType = desc ?: rawType,
                        tradeDate = date,
                        quantity = signedQty?.abs(),
                        price = nav,
                        amount = signedAmt?.abs(),
                        currency = "INR",
                        accountMasked = folioMasked,
                        panMasked = holderPan,
                        notes = desc,
                        confidence = when {
                            mappedType == null -> 0.5
                            navDerived -> 0.85
                            date == null -> 0.6
                            else -> 1.0
                        },
                        warnings = txWarnings,
                        rawFields = rawFields,
                    )
                }

                if (staged.isNotEmpty()) {
                    val emitted = MfCasStaged.emit(
                        inputBuffer = staged,
                        dropReprintedStampDuty = source == SourceKind.KFINTECH_CAS || rta == "KFINTECH",
                    )
                    transactions += emitted.transactions
                    warnings += emitted.warnings
                    skippedRows += emitted.skippedRows
                }
            }
        }

        if (holdings.isEmpty() && transactions.isEmpty()) {
            warnings += "No mutual fund holdings or transactions were found in the casparser JSON."
        }

        return ParseResult(
            source = source,
            transactions = transactions,
            holdings = holdings,
            panMasked = panMasked,
            periodStart = periodStart,
            periodEnd = periodEnd,
            warnings = warnings,
            skippedRows = skippedRows,
        )
    }

    private fun mapCasparserType(
        rawType: String,
        signedUnits: BigDecimal?,
        warnings: MutableList<String>,
    ): TxType? = when (rawType) {
        "PURCHASE", "PURCHASE_SIP", "DIVIDEND_REINVEST" -> TxType.PURCHASE
        "REDEMPTION" -> TxType.REDEMPTION
        "DIVIDEND_PAYOUT" -> TxType.DIVIDEND
        "SWITCH_IN" -> TxType.SWITCH_IN
        "SWITCH_OUT" -> TxType.SWITCH_OUT
        "SWITCH_IN_MERGER", "GIFT_IN", "TRANSMISSION_IN" -> TxType.TRANSFER_IN
        "SWITCH_OUT_MERGER", "GIFT_OUT", "TRANSMISSION_OUT" -> TxType.TRANSFER_OUT
        "STT_TAX", "STAMP_DUTY_TAX", "TDS_TAX" -> TxType.CHARGE
        "SEGREGATION", "BONUS" -> TxType.CORPORATE_ACTION
        "REVERSAL" -> if ((signedUnits?.signum() ?: 0) < 0) TxType.REDEMPTION else null
        else -> {
            warnings += "Unrecognised casparser transaction type '$rawType'; classify in review"
            null
        }
    }

    private fun str(value: Any?): String? =
        (value as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

    private fun parseDate(value: Any?): LocalDate? =
        str(value)?.let { parseCasDate(it, null) }

    private fun decimal(value: Any?): BigDecimal? {
        val raw = when (value) {
            null -> return null
            is MiniJson.JsonNumber -> value.raw
            is String -> value.trim()
            else -> return null
        }
        if (raw.isEmpty() || raw.length > 64 || raw.contains('e', ignoreCase = true)) return null
        return parseDecimal(raw.replace(",", ""))
    }
}
