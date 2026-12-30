package com.homefolio.ingest

import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Generic column mapper, transliterated from Chavanni
 * `parsers/mapped.py` + `parsers/mapped_columns.py` ("Match the
 * columns yourself"): any broker CSV/XLSX whose headers no recipe
 * knows can still import once each column is given a meaning.
 * Nothing here guesses: dates, numbers, words and instrument
 * names are asked about when unclear (`mapped.py:1-7`).
 *
 * Adaptations for Homefolio's preview model (documented
 * divergence): Chavanni blocks preview until every question is
 * answered (`mapped.py:1848-1867`, `parse_mapped:1983-1990`);
 * here [analyze] reports the same questions/errors and [parse]
 * keeps an unanswered row in the preview as needs-review (the
 * unknown value null, a warning naming the question) instead of
 * refusing the file, while leave-out rows (cancelled status,
 * restricted type words, totals, footnotes) are skipped and
 * counted. Amount is stored gross (quantity x price) per the
 * ingest convention; an after-charges amount is converted back
 * only when the basis is answered or proven by every row.
 *
 * There is no catalogue/account database in core:ingest, so
 * instrument candidates and saved-mapping storage are the app
 * layer's job. Core provides the question/answer shapes, the
 * saved-mapping signature/merge/find/list/delete logic
 * (`mapped_columns.py:815-924`) and a tolerant encode/decode for
 * persistence; the UI that asks the questions is still to wire.
 */

enum class MappedField {
    IGNORE, DATE, TYPE, NAME, ISIN, TICKER, QUANTITY, BUY_QUANTITY,
    SELL_QUANTITY, PRICE, AMOUNT, FEES, STT, TRANSACTION_ID, ACCOUNT,
}

enum class TypeSource { COLUMN, QUANTITY_SIGN, BUY_SELL_COLUMNS, ALL_PURCHASES }
enum class WordMeaning { BUY, SELL, LEAVE_OUT }
enum class DateOrder { DMY, MDY }
enum class AmountBasis { BEFORE_CHARGES, AFTER_CHARGES }

/**
 * Answer when a total-charges column sits beside component fee/STT
 * columns: read the total alone, the components alone, or sum
 * everything (Chavanni sums every mapped fees column; the user
 * there can also leave the total unmapped). Null = unanswered
 * question; charges stay unknown, never double-counted.
 */
enum class ChargesTotalChoice { TOTAL, COMPONENTS, SUM }

/** A user's instrument answer for one name/ticker question. */
data class InstrumentAnswer(
    val isin: String? = null,
    val ticker: String? = null,
    val name: String? = null,
    val kind: String? = null,
    /** The user picked an instrument that already exists. */
    val existing: Boolean = false,
)

data class ColumnMapping(
    /** One meaning per column, same order as the file's headers. */
    val fields: List<MappedField>,
    /** Asset kind answer; null = not chosen yet (a question). */
    val fileKind: MappedFileKind? = null,
    val typeSource: TypeSource? = null,
    /** Type-column word (normKey) -> meaning, user answers. */
    val wordMeanings: Map<String, WordMeaning> = emptyMap(),
    /** Status column index -> word (normKey) -> meaning. */
    val statusMeanings: Map<Int, Map<String, StatusMeaning>> = emptyMap(),
    val dateOrder: DateOrder? = null,
    val amountBasis: AmountBasis? = null,
    /** Fee cells print as negatives (credits) in this file. */
    val chargesAreCredits: Boolean = false,
    val chargesTotalChoice: ChargesTotalChoice? = null,
    /** Headings this mapping was made for; empty = not declared. */
    val columns: List<String> = emptyList(),
    /** "csv" or "excel" (Chavanni mapping file_kind), if known. */
    val sourceFileKind: String? = null,
    val sheet: String? = null,
    val accountName: String = "",
    /** Instrument question key -> answer. */
    val instruments: Map<String, InstrumentAnswer> = emptyMap(),
    /** This mapping came from a saved mapping (not persisted). */
    val usedSavedMapping: Boolean = false,
    /** The date order came from a saved mapping (not persisted). */
    val dateOrderFromSaved: Boolean = false,
)

enum class MappingQuestionKind {
    KIND, ACCOUNT_NAME, DATE_COLUMN, IDENTITY_COLUMN, PRICE_OR_AMOUNT,
    TYPE_SOURCE, QUANTITY_COLUMN, BUY_SELL_COLUMNS, TYPE_WORD,
    STATUS_WORD, DATE_ORDER, AMOUNT_BASIS, CHARGES_CREDITS, INSTRUMENT,
    SHEET, CHARGES_TOTAL,
}

data class MappingQuestion(
    val kind: MappingQuestionKind,
    val message: String,
    val columnIndex: Int? = null,
    val word: String? = null,
    /** Blocking questions must be answered before rows can import. */
    val blocking: Boolean = true,
    val count: Int = 1,
    /** Suggested answer ("buy"/"sell"/"leave_out"/"use"/"dmy"...). */
    val suggested: String? = null,
    /** Current answer, when one is already chosen. */
    val value: String? = null,
    val allowed: List<String> = emptyList(),
    /** Restricted type words can only be left out. */
    val restricted: Boolean = false,
    /** Stable key for instrument questions ("ticker:RELIANCE"). */
    val key: String? = null,
)

data class MappingAnalysis(
    val columns: List<String>,
    /** Effective mapping: proven/answered values filled in. */
    val mapping: ColumnMapping,
    val questions: List<MappingQuestion>,
    /** First 20 errors; [errorCount] is the true total. */
    val errors: List<String>,
    /** Left-out reason -> row count (totals, cancelled, ...). */
    val leftOut: Map<String, Int>,
    val sampleRows: List<List<String>>,
    val warnings: List<String> = emptyList(),
    val errorCount: Int = errors.size,
    val savedMappingId: Long? = null,
    val usedSavedMapping: Boolean = false,
) {
    val canPreview: Boolean
        get() = errors.isEmpty() && questions.none { it.blocking }

    /** Chavanni's `missing` list: blocking questions in order. */
    val missing: List<String>
        get() = questions.filter { it.blocking }.map { it.message }
}

/**
 * One saved mapping as stored by the app layer. Only [committed]
 * mappings are ever found/applied (Chavanni joins import_files
 * with status='committed', `mapped_columns.py:831-847`).
 */
data class SavedColumnMapping(
    val id: Long,
    val importFileId: Long?,
    val fileKind: String,
    val columns: List<String>,
    val signature: String,
    val mapping: ColumnMapping,
    val createdAt: String,
    val committed: Boolean = false,
)

/** Strict mapped-number outcome (`parse_mapped_number`). */
data class MappedNumberResult(
    val value: BigDecimal?,
    /** "ambiguous", "invalid" or "blank" when [value] is null. */
    val error: String? = null,
)

enum class DateCellKind { EMPTY, FIXED, NUMERIC, INVALID }

/** One date cell classified (`_classify_date_text`). */
data class DateCellClassification(
    val raw: String,
    val kind: DateCellKind,
    val dmy: LocalDate? = null,
    val mdy: LocalDate? = null,
    val error: String? = null,
)

/** Date-order resolution (`_resolve_date_order`). */
data class DateOrderResolution(
    val order: DateOrder?,
    val questionNeeded: Boolean,
    val questionValue: DateOrder?,
    val reason: String?,
    val missing: List<String>,
    val errors: List<String>,
)

object ColumnMapper {

    private val QTY_WORDS = setOf("qty", "quantity", "units", "unit", "shares", "share")
    private val ID_WORDS = setOf("id", "no", "number", "ref", "reference", "code")
    private val FEE_WORDS = setOf(
        "fee", "fees", "brokerage", "commission", "charges", "charge", "gst",
        "stamp", "stampduty", "sebi", "turnover", "dp", "cgst", "sgst",
        "igst", "cess", "expense", "expenses",
    )
    private val BUY_WORDS = setOf("buy", "b", "purchase", "sip", "subscription", "allotment")
    private val SELL_WORDS = setOf("sell", "s", "redemption", "redeem", "sale")
    private val RESTRICTED_PARTS = listOf("switch", "dividend", "bonus", "split")
    private const val MAX_REPORTED_ERRORS = 20
    private const val MAX_MAPPED_FIELD_CHARS = 300
    // Chavanni imports these bounds from ledger.mutations; aligned
    // here with Homefolio's ledger decimal bounds (precision 40).
    // ledger/mutations.py:522-523, imported by mapped_columns.py.
    private const val MAX_INTEGER_DIGITS = 15
    private const val MAX_DECIMAL_PLACES = 8

    /** Keep the first 20 errors and count the rest (`_Errors`). */
    private class ErrorCollector {
        val items = mutableListOf<String>()
        var total = 0
        fun add(message: String) {
            total++
            if (items.size < MAX_REPORTED_ERRORS) items += maskPansInText(message)
        }
    }

    private fun short(value: String, limit: Int = 40): String {
        val text = maskPansInText(value.trim().replace(Regex("""\s+"""), " "))
        return if (text.length > limit) text.take(limit - 3) + "..." else text
    }

    private fun quoted(value: String): String = "'${short(value)}'"

    // ------------------------------------------------------------------
    // Field suggestions (`_suggest_field`, mapped_columns.py:724-785)
    // ------------------------------------------------------------------

    fun suggestField(header: String): MappedField {
        val tokens = unicodeWords(header)
        if (tokens.isEmpty()) return MappedField.IGNORE
        val joined = tokens.joinToString("")
        val set = tokens.toSet()
        if ("pran" in set || "nps" in set ||
            set.any {
                it in setOf(
                    "pension", "asset_class", "nps_tier", "voluntary_amount",
                    "nps_charge", "nps_scheme_change",
                )
            } ||
            joined in setOf(
                "schemecode", "changeid", "npschangeid", "npscharge",
                "npsschemechange", "voluntaryamount",
            )
        ) {
            return MappedField.IGNORE
        }
        if ("isin" in tokens || joined.startsWith("isin")) return MappedField.ISIN
        if ("stt" in tokens || "securitiestransactiontax" in joined) return MappedField.STT
        if (set.any { it in ID_WORDS } &&
            set.any { it in setOf("trade", "txn", "transaction", "order", "ref", "reference") }
        ) {
            return MappedField.TRANSACTION_ID
        }
        // "Unit Price"/"NAV per share" is a price; plural Units/Shares quantity.
        if (set.any { it == "unit" || it == "share" } &&
            set.any { it in setOf("price", "rate", "nav") } &&
            set.none { it in FEE_WORDS }
        ) {
            return MappedField.PRICE
        }
        if (set.any { it == "buy" || it == "purchase" } && set.any { it in QTY_WORDS }) {
            return MappedField.BUY_QUANTITY
        }
        if (set.any { it in setOf("sell", "sale", "redemption") } &&
            set.any { it in QTY_WORDS }
        ) {
            return MappedField.SELL_QUANTITY
        }
        if (set.any { it in QTY_WORDS }) return MappedField.QUANTITY
        if (set.any { it in FEE_WORDS }) return MappedField.FEES
        if (set.any {
                it in setOf("amount", "amt", "value", "total", "consideration", "proceeds")
            }
        ) {
            return MappedField.AMOUNT
        }
        if (set.any {
                it in setOf("price", "rate", "nav", "avgprice", "averageprice", "tradeprice")
            }
        ) {
            return MappedField.PRICE
        }
        if (set.any { it in setOf("date", "dt", "day") }) return MappedField.DATE
        if (set.any {
                it in setOf("type", "side", "action", "buysell", "transactiontype", "ordertype")
            } || joined in setOf("bs", "buysell", "transactiontype", "ordertype")
        ) {
            return MappedField.TYPE
        }
        if (set.any {
                it in setOf("ticker", "symbol", "tradingsymbol", "scripcode", "script")
            }
        ) {
            return MappedField.TICKER
        }
        if (set.any {
                it in setOf("folio", "account", "accountno", "demat", "clientid")
            }
        ) {
            return MappedField.ACCOUNT
        }
        if (set.any {
                it in setOf(
                    "name", "stock", "scheme", "fund", "scrip", "security",
                    "instrument", "company", "description",
                )
            }
        ) {
            return MappedField.NAME
        }
        if (set.any { it == "cost" || it == "average" }) return MappedField.PRICE
        return MappedField.IGNORE
    }

    /** Suggested fields; single-meaning fields used once, fees repeat. */
    fun suggestFields(headers: List<String>): List<MappedField> {
        val used = mutableSetOf<MappedField>()
        return headers.map { header ->
            val field = suggestField(header)
            when {
                field == MappedField.FEES -> field
                field != MappedField.IGNORE && field in used -> MappedField.IGNORE
                else -> {
                    if (field != MappedField.IGNORE) used += field
                    field
                }
            }
        }
    }

    private val TOTAL_CHARGE_HEADINGS = setOf(
        "charges", "charge", "totalcharges", "chargestotal", "totalfees",
    )

    /**
     * Charge columns to sum for [choice], or null when a
     * total-named fees column sits beside component fee/STT
     * columns and the question is unanswered. Summing both
     * double-counts a breakdown; picking one guesses.
     */
    private fun chargeColumnsForChoice(
        fields: List<MappedField>,
        headers: List<String>,
        choice: ChargesTotalChoice?,
    ): List<Int>? {
        val all = fields.indices.filter {
            fields[it] == MappedField.FEES || fields[it] == MappedField.STT
        }
        val totals = all.filter {
            normalizeHeader(headers.getOrElse(it) { "" }) in TOTAL_CHARGE_HEADINGS
        }
        val components = all - totals.toSet()
        if (totals.isEmpty() || components.isEmpty()) return all
        return when (choice) {
            null -> null
            ChargesTotalChoice.TOTAL -> totals
            ChargesTotalChoice.COMPONENTS -> components
            ChargesTotalChoice.SUM -> all
        }
    }

    /** Suggested meaning of one type-column word, or null (`_suggest_word`). */
    fun suggestWordMeaning(word: String): WordMeaning? {
        val low = Normalizer.normalize(word, Normalizer.Form.NFKC)
            .lowercase().trim().replace(Regex("""\s+"""), " ")
        val compact = normKey(word)
        if (RESTRICTED_PARTS.any { it in word.lowercase().trim() }) {
            return WordMeaning.LEAVE_OUT
        }
        if (low in BUY_WORDS || compact in BUY_WORDS) return WordMeaning.BUY
        if (low in SELL_WORDS || compact in SELL_WORDS) return WordMeaning.SELL
        return null
    }

    fun typeWordRestricted(word: String): Boolean =
        RESTRICTED_PARTS.any { it in word.lowercase().trim() }

    /**
     * Default mapping (`_default_mapping`, mapped_columns.py:963-983):
     * suggested fields, plus a buy/sell word column promoted to TYPE
     * only when it holds both buy and sell words and nothing else
     * (one word alone proves nothing). Everything else is an
     * unanswered question: kind, account, date order, type source
     * and amount basis are never guessed here. [analyze] fills in
     * only what the file itself proves.
     */
    fun defaultMapping(data: TabularData): ColumnMapping {
        var fields = suggestFields(data.headers)
        if (fields.none {
                it in setOf(
                    MappedField.TYPE, MappedField.BUY_QUANTITY,
                    MappedField.SELL_QUANTITY,
                )
            }
        ) {
            val typeIdx = fields.indices.firstOrNull { idx ->
                fields[idx] == MappedField.IGNORE &&
                    columnWordCounts(data, idx).keys
                        .map { suggestWordMeaning(it) }.toSet() ==
                    setOf(WordMeaning.BUY, WordMeaning.SELL)
            }
            if (typeIdx != null) {
                fields = fields.toMutableList().also { it[typeIdx] = MappedField.TYPE }
            }
        }
        return ColumnMapping(fields = fields, columns = data.headers)
    }

    /** Words of one column with counts, ignoring single-cell rows. */
    private fun columnWordCounts(data: TabularData, idx: Int): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        for (row in data.rows) {
            val cell = row.fields.getOrNull(idx)?.trim().orEmpty()
            if (cell.isEmpty()) continue
            if (row.fields.count { it.isNotBlank() } <= 1) continue
            counts[cell] = (counts[cell] ?: 0) + 1
        }
        return counts
    }

    /**
     * A column without a meaning that mostly names transaction
     * types, sales among them (`column_that_says_sell`).
     */
    fun columnThatSaysSell(data: TabularData, fields: List<MappedField>): Int? {
        for (idx in fields.indices) {
            if (fields[idx] != MappedField.IGNORE) continue
            val words = columnWordCounts(data, idx)
            val known = words.filterKeys { suggestWordMeaning(it) != null }
            if (known.keys.any { suggestWordMeaning(it) == WordMeaning.SELL } &&
                known.values.sum() * 2 > words.values.sum()
            ) {
                return idx
            }
        }
        return null
    }

    private fun npsNotice(columns: List<String>): String? {
        val hits = columns.filter { name ->
            val tokens = unicodeWords(name)
            val joined = tokens.joinToString("")
            tokens.any { it in setOf("pran", "nps", "pension") } ||
                joined in setOf(
                    "schemecode", "nps_tier", "npstier", "assetclass",
                    "voluntaryamount", "npscharge", "npsschemechange",
                    "changeid", "npschangeid",
                )
        }
        if (hits.isEmpty()) return null
        return "This file has NPS columns (" + hits.take(5).joinToString() +
            (if (hits.size > 5) " and others" else "") +
            "). Column mapping imports shares/ETFs and mutual funds only; " +
            "it does not offer NPS contributions or scheme changes."
    }

    // ------------------------------------------------------------------
    // Strict numbers (`parse_mapped_number`, mapped_columns.py:465-553)
    // ------------------------------------------------------------------

    private val GROUPING_WESTERN = Regex("""^[0-9]{1,3}(?:,[0-9]{3})+$""")
    private val GROUPING_INDIAN = Regex("""^[0-9]{1,3}(?:,[0-9]{2})*,[0-9]{3}$""")
    private val CURRENCY_PREFIX = Regex("""^(?:₹|rs\.?|inr)\s*""", RegexOption.IGNORE_CASE)
    private val CURRENCY_SUFFIX = Regex("""\s*(?:₹|rs\.?|inr)$""", RegexOption.IGNORE_CASE)

    private fun validCommaGrouping(text: String): Boolean =
        GROUPING_WESTERN.matches(text) || GROUPING_INDIAN.matches(text)

    private fun numberOutOfRange(value: BigDecimal): Boolean {
        if (value.signum() == 0) return false
        val integerDigits = value.precision() - value.scale()
        return integerDigits > MAX_INTEGER_DIGITS || value.scale() > MAX_DECIMAL_PLACES
    }

    /**
     * Parse one mapped cell's number: Indian/western grouping, ₹,
     * brackets or minus; refuse ambiguity. Unlike the tolerant
     * broker [parseDecimal], a malformed grouping ("1,23"), a
     * European decimal comma ("1.234,56"), internal spaces, a
     * double sign ("(-5)") or trailing text is never guessed.
     */
    fun parseMappedNumber(raw: String?): MappedNumberResult {
        var text = raw?.trim().orEmpty()
            .replace('\u00A0', ' ').replace('\u2212', '-')
        if (text.isEmpty()) return MappedNumberResult(null, "blank")
        var negative = false
        if (text.startsWith("(") && text.endsWith(")")) {
            negative = true
            text = text.substring(1, text.length - 1).trim()
        }
        // Rupee sign or Rs./INR before or after the number.
        text = text.replace(CURRENCY_PREFIX, "").replace(CURRENCY_SUFFIX, "").trim()
        if (text.startsWith("+")) {
            text = text.substring(1).trim()
        } else if (text.startsWith("-")) {
            if (negative) return MappedNumberResult(null, "invalid")
            negative = true
            text = text.substring(1).trim()
        }
        text = text.replace(CURRENCY_PREFIX, "").trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) {
            return MappedNumberResult(null, "invalid")
        }
        if (Regex("""^(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)[eE][+-]?[0-9]+$""").matches(text)) {
            val parsed = try {
                BigDecimal(text)
            } catch (e: NumberFormatException) {
                return MappedNumberResult(null, "invalid")
            }
            if (numberOutOfRange(parsed)) return MappedNumberResult(null, "invalid")
            var value = if (negative && parsed.signum() != 0) parsed.negate() else parsed
            if (value.scale() < 0) value = value.setScale(0)
            return MappedNumberResult(value)
        }
        if (!Regex("""^[0-9.,]+$""").matches(text) || text.none { it.isDigit() }) {
            return MappedNumberResult(null, "invalid")
        }
        val commas = text.count { it == ',' }
        val dots = text.count { it == '.' }
        if (dots > 1) return MappedNumberResult(null, "ambiguous")
        val digits: String = when {
            commas > 0 && dots > 0 -> {
                val dotPos = text.indexOf('.')
                if (text.indices.any { text[it] == ',' && it > dotPos }) {
                    // 1.234,56 is a European decimal/comma form.
                    return MappedNumberResult(null, "ambiguous")
                }
                val intPart = text.substringBefore('.')
                val fracPart = text.substringAfter('.')
                if (fracPart.isEmpty() || !fracPart.all { it.isDigit() } || intPart.isEmpty()) {
                    return MappedNumberResult(null, "invalid")
                }
                if (!validCommaGrouping(intPart)) {
                    return MappedNumberResult(null, "ambiguous")
                }
                intPart.replace(",", "") + "." + fracPart
            }
            commas > 0 -> {
                if (!validCommaGrouping(text)) {
                    // 1,23 looks like a decimal comma or malformed grouping.
                    return MappedNumberResult(null, "ambiguous")
                }
                text.replace(",", "")
            }
            dots > 0 -> {
                if (!Regex("""^(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)$""").matches(text)) {
                    return MappedNumberResult(null, "invalid")
                }
                text
            }
            else -> text
        }
        val parsed = try {
            BigDecimal(digits)
        } catch (e: NumberFormatException) {
            return MappedNumberResult(null, "invalid")
        }
        if (numberOutOfRange(parsed)) return MappedNumberResult(null, "invalid")
        return MappedNumberResult(
            if (negative && parsed.signum() != 0) parsed.negate() else parsed,
        )
    }

    private fun numberErrorMessage(error: String?): String =
        if (error == "ambiguous") "can be read in two ways" else "isn't a number"

    // ------------------------------------------------------------------
    // Date classification (`_classify_date_text`, mapped_columns.py:573-675)
    // ------------------------------------------------------------------

    private fun expandTwoDigitYear(yearText: String): Int {
        val year = yearText.toInt()
        return if (yearText.length == 2) {
            if (year >= 70) 1900 + year else 2000 + year
        } else {
            year
        }
    }

    private val MONTH_NAMES = mapOf(
        "jan" to 1, "january" to 1, "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3, "apr" to 4, "april" to 4,
        "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8, "sep" to 9, "september" to 9,
        "oct" to 10, "october" to 10, "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12,
    )

    fun classifyMappedDate(raw: String?): DateCellClassification {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return DateCellClassification("", DateCellKind.EMPTY)
        val stamp = Regex(
            """^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?:[T ](\d{1,2}):(\d{2})""" +
                """(?::(\d{2})(?:\.(\d+))?)?\s*(?:AM|PM)?\s*(Z|[+-]\d{2}:?\d{2})?)?$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)
        if (stamp != null) {
            val year = stamp.groupValues[1].toInt()
            val month = stamp.groupValues[2].toInt()
            val day = stamp.groupValues[3].toInt()
            val zone = stamp.groupValues[8]
            var offsetSeconds: Int? = null
            if (zone.isNotEmpty()) {
                if (zone.equals("Z", ignoreCase = true)) {
                    offsetSeconds = 0
                } else {
                    val sign = if (zone[0] == '+') 1 else -1
                    val digits = zone.substring(1).replace(":", "")
                    val total = sign * (digits.substring(0, 2).toInt() * 3600 +
                        digits.substring(2, 4).toInt() * 60)
                    // Python timezone() requires strictly inside +/-24h.
                    if (total <= -24 * 3600 || total >= 24 * 3600) {
                        return DateCellClassification(
                            text, DateCellKind.INVALID,
                            error = "isn't a date we can read",
                        )
                    }
                    offsetSeconds = total
                }
            }
            val moment = try {
                LocalDateTime.of(
                    year, month, day,
                    stamp.groupValues[4].toIntOrNull() ?: 0,
                    stamp.groupValues[5].toIntOrNull() ?: 0,
                    stamp.groupValues[6].toIntOrNull() ?: 0,
                    (stamp.groupValues[7].ifEmpty { "0" }
                        .padEnd(6, '0').take(6).toInt()) * 1000,
                )
            } catch (e: RuntimeException) {
                return DateCellClassification(
                    text, DateCellKind.INVALID,
                    error = "isn't a date we can read",
                )
            }
            val date = if (offsetSeconds != null) {
                // Convert the instant to IST (UTC+05:30) before dating it.
                moment.plusSeconds(5L * 3600 + 30 * 60 - offsetSeconds).toLocalDate()
            } else {
                moment.toLocalDate()
            }
            return DateCellClassification(text, DateCellKind.FIXED, dmy = date, mdy = date)
        }
        // Numeric dates with an optional time part (the time values
        // themselves are not validated, as in Chavanni).
        val numeric = Regex(
            """^(\d{1,2})[./-](\d{1,2})[./-](\d{2}|\d{4})(?:\s+\d{1,2}:\d{2}""" +
                """(?::\d{2}(?:\.\d+)?)?(?:\s*(?:AM|PM))?)?$""",
            RegexOption.IGNORE_CASE,
        ).matchEntire(text)
        if (numeric != null) {
            val a = numeric.groupValues[1].toInt()
            val b = numeric.groupValues[2].toInt()
            val year = expandTwoDigitYear(numeric.groupValues[3])
            val dmy = runCatching { LocalDate.of(year, b, a) }.getOrNull()
            val mdy = runCatching { LocalDate.of(year, a, b) }.getOrNull()
            if (dmy == null && mdy == null) {
                return DateCellClassification(
                    text, DateCellKind.INVALID,
                    error = "isn't a date we can read",
                )
            }
            return DateCellClassification(text, DateCellKind.NUMERIC, dmy = dmy, mdy = mdy)
        }
        // Month names: 10 Apr 2026, 10-Apr-26, Apr 10, 2026, with time.
        var cleaned = text.replace(
            Regex(
                """\s+\d{1,2}:\d{2}(?::\d{2}(?:\.\d+)?)?""" +
                    """(?:\s*(?:Z|[+-]\d{2}:?\d{2}))?(?:\s*(?:AM|PM))?$""",
                RegexOption.IGNORE_CASE,
            ),
            "",
        )
        cleaned = cleaned.replace(",", " ").replace(Regex("""\s+"""), " ").trim()
        val dayFirst = Regex(
            """^(\d{1,2})([ /-])([A-Za-z]+)\2(\d{4}|\d{2})$""",
        ).matchEntire(cleaned)
        val monthFirst = Regex(
            """^([A-Za-z]+) (\d{1,2}) (\d{4}|\d{2})$""",
        ).matchEntire(cleaned)
        val dayFirstNoYear = Regex("""^(\d{1,2}) ([A-Za-z]+)$""").matchEntire(cleaned)
        val parsed: Triple<Int, Int, String?>? = when {
            dayFirst != null -> {
                val month = MONTH_NAMES[dayFirst.groupValues[3].lowercase()]
                // Space, dash and slash forms only, as in the format list:
                // "10 Apr-2026" mixes separators and is not a format.
                if (month == null) {
                    null
                } else {
                    Triple(dayFirst.groupValues[1].toInt(), month, dayFirst.groupValues[4])
                }
            }
            monthFirst != null -> {
                val month = MONTH_NAMES[monthFirst.groupValues[1].lowercase()]
                if (month == null) {
                    null
                } else {
                    Triple(monthFirst.groupValues[2].toInt(), month, monthFirst.groupValues[3])
                }
            }
            dayFirstNoYear != null -> {
                val month = MONTH_NAMES[dayFirstNoYear.groupValues[2].lowercase()]
                if (month == null) {
                    null
                } else {
                    Triple(dayFirstNoYear.groupValues[1].toInt(), month, null)
                }
            }
            else -> null
        }
        if (parsed != null) {
            val (day, month, yearText) = parsed
            if (yearText == null) {
                // strptime defaults to 1900, so 29 Feb has no year and
                // is simply unreadable; other days report "has no year".
                return if (runCatching { LocalDate.of(1900, month, day) }.isSuccess) {
                    DateCellClassification(text, DateCellKind.INVALID, error = "has no year")
                } else {
                    DateCellClassification(
                        text, DateCellKind.INVALID,
                        error = "isn't a date we can read",
                    )
                }
            }
            // Month-name two-digit years pivot at 69 (strptime %y),
            // unlike numeric dates which pivot at 70.
            val year = if (yearText.length == 2) {
                val y = yearText.toInt()
                if (y >= 69) 1900 + y else 2000 + y
            } else {
                yearText.toInt()
            }
            val date = runCatching { LocalDate.of(year, month, day) }.getOrNull()
                ?: return DateCellClassification(
                    text, DateCellKind.INVALID,
                    error = "isn't a date we can read",
                )
            return DateCellClassification(text, DateCellKind.FIXED, dmy = date, mdy = date)
        }
        return DateCellClassification(
            text, DateCellKind.INVALID,
            error = "isn't a date we can read",
        )
    }

    private fun dateForOrder(cell: DateCellClassification, order: DateOrder?): LocalDate? =
        when (cell.kind) {
            DateCellKind.FIXED -> cell.dmy
            DateCellKind.NUMERIC -> when (order) {
                DateOrder.DMY -> cell.dmy
                DateOrder.MDY -> cell.mdy
                null -> null
            }
            else -> null
        }

    /** DMY/MDY when an unambiguous numeric date proves it, else null. */
    fun dateOrderEvidence(data: TabularData, fields: List<MappedField>): DateOrder? {
        val idx = fields.indexOf(MappedField.DATE)
        if (idx < 0) return null
        var dmy = false
        var mdy = false
        for (row in data.rows) {
            val cell = classifyMappedDate(row.fields.getOrNull(idx))
            if (cell.kind != DateCellKind.NUMERIC) continue
            if (cell.dmy != null && cell.mdy == null) dmy = true
            if (cell.mdy != null && cell.dmy == null) mdy = true
        }
        return when {
            dmy && !mdy -> DateOrder.DMY
            mdy && !dmy -> DateOrder.MDY
            else -> null
        }
    }

    /**
     * Resolve the date order over [rows] (`_resolve_date_order`,
     * mapped_columns.py:1295-1413): evidence settles it, conflicting
     * evidence is an error, a saved order contradicted by the file
     * is re-asked, an answered order stays changeable while
     * ambiguous dates remain, and unanswered ambiguity is a
     * question — never an Indian-default guess.
     */
    fun resolveDateOrder(
        rows: List<TabularRow>,
        dateColumn: Int?,
        dateHeading: String,
        requested: DateOrder?,
        fromSaved: Boolean,
    ): DateOrderResolution {
        if (dateColumn == null) {
            return DateOrderResolution(null, false, null, null, emptyList(), emptyList())
        }
        val errors = mutableListOf<String>()
        val evidence = mutableMapOf<DateOrder, MutableList<Pair<TabularRow, DateCellClassification>>>(
            DateOrder.DMY to mutableListOf(),
            DateOrder.MDY to mutableListOf(),
        )
        val ambiguous = mutableListOf<Pair<TabularRow, DateCellClassification>>()
        for (row in rows) {
            val raw = row.fields.getOrNull(dateColumn)?.trim().orEmpty()
            if (raw.isEmpty()) continue
            val cell = classifyMappedDate(raw)
            when (cell.kind) {
                DateCellKind.EMPTY -> Unit
                DateCellKind.INVALID -> errors +=
                    "Row ${row.lineNumber}, $dateHeading: ${quoted(raw)} " +
                    "${cell.error ?: "isn't a date we can read"}."
                DateCellKind.FIXED -> Unit
                DateCellKind.NUMERIC -> when {
                    cell.dmy != null && cell.mdy == null ->
                        evidence.getValue(DateOrder.DMY) += row to cell
                    cell.mdy != null && cell.dmy == null ->
                        evidence.getValue(DateOrder.MDY) += row to cell
                    else -> ambiguous += row to cell
                }
            }
        }
        val dmyEvidence = evidence.getValue(DateOrder.DMY)
        val mdyEvidence = evidence.getValue(DateOrder.MDY)
        if (dmyEvidence.isNotEmpty() && mdyEvidence.isNotEmpty()) {
            val (dRow, dCell) = dmyEvidence.first()
            val (mRow, mCell) = mdyEvidence.first()
            errors += "Row ${dRow.lineNumber}, $dateHeading: ${quoted(dCell.raw)} " +
                "is day/month/year, but Row ${mRow.lineNumber}, $dateHeading: " +
                "${quoted(mCell.raw)} is month/day/year. Check the date order."
            return DateOrderResolution(null, false, null, null, emptyList(), errors)
        }
        val evidenceOrder = when {
            dmyEvidence.isNotEmpty() -> DateOrder.DMY
            mdyEvidence.isNotEmpty() -> DateOrder.MDY
            else -> null
        }
        if (evidenceOrder != null) {
            if (requested != null && requested != evidenceOrder) {
                if (fromSaved) {
                    val reason = "The saved date order is contradicted by this " +
                        "file; choose the order again."
                    return DateOrderResolution(
                        order = null,
                        questionNeeded = true,
                        questionValue = null,
                        reason = reason,
                        missing = listOf(
                            "Choose the date order for the $dateHeading column: " +
                                "day/month/year or month/day/year (the saved " +
                                "order contradicts this file).",
                        ),
                        errors = errors,
                    )
                }
                val (row0, cell0) = evidence.getValue(evidenceOrder).first()
                errors += "Row ${row0.lineNumber}, $dateHeading: " +
                    "${quoted(cell0.raw)} doesn't fit the chosen " +
                    (if (requested == DateOrder.MDY) {
                        "month/day/year"
                    } else {
                        "day/month/year"
                    }) + " date order."
                return DateOrderResolution(requested, false, null, null, emptyList(), errors)
            }
            // An unambiguous date settles the column.
            return DateOrderResolution(evidenceOrder, false, null, null, emptyList(), errors)
        }
        if (requested != null) {
            // Keep the question while ambiguous dates remain, so the
            // choice stays changeable; validate under the chosen order.
            for ((row, cell) in ambiguous) {
                if (cell.dmy == null && requested == DateOrder.DMY) {
                    errors += "Row ${row.lineNumber}, $dateHeading: " +
                        "${quoted(cell.raw)} isn't a valid date in day/month/year order."
                } else if (cell.mdy == null && requested == DateOrder.MDY) {
                    errors += "Row ${row.lineNumber}, $dateHeading: " +
                        "${quoted(cell.raw)} isn't a valid date in month/day/year order."
                }
            }
            return DateOrderResolution(
                requested, ambiguous.isNotEmpty(), requested, null, emptyList(), errors,
            )
        }
        if (ambiguous.isNotEmpty()) {
            val reason = if (fromSaved) {
                "The saved date order is contradicted by this file; choose the order again."
            } else {
                null
            }
            val missing = if (reason != null) {
                "Choose the date order for the $dateHeading column: " +
                    "day/month/year or month/day/year (the saved order " +
                    "contradicts this file)."
            } else {
                "Choose the date order for the $dateHeading column: " +
                    "day/month/year or month/day/year."
            }
            return DateOrderResolution(null, true, null, reason, listOf(missing), errors)
        }
        return DateOrderResolution(null, false, null, null, emptyList(), errors)
    }

    // ------------------------------------------------------------------
    // Evaluation (`_evaluate`, mapped.py:161-1867, core logic)
    // ------------------------------------------------------------------

    private enum class RowDisposition {
        ACTIVE, LEFT_OUT, STATUS_SKIP, STATUS_PENDING,
        TYPE_LEAVE_OUT, BLANK_TYPE, UNKNOWN_TYPE,
    }

    private class RowState(
        val row: TabularRow,
        var disposition: RowDisposition,
        var leftReason: String? = null,
        var forcedMeaning: WordMeaning? = null,
    )

    private class Evaluation(
        val fields: List<MappedField>,
        val typeSource: TypeSource?,
        val effectiveMapping: ColumnMapping,
        val questions: List<MappingQuestion>,
        val errors: ErrorCollector,
        val warnings: List<String>,
        val leftOut: Map<String, Int>,
        val rowStates: List<RowState>,
        val rowErrors: Map<Int, List<String>>,
        val dateResolution: DateOrderResolution,
        val amountBasisNeeded: Boolean,
        val negativeChargesSeen: Boolean,
    ) {
        val activeRows: List<TabularRow>
            get() = rowStates.filter { it.disposition == RowDisposition.ACTIVE }
                .map { it.row }
    }

    private fun colIndex(fields: List<MappedField>, field: MappedField): Int? =
        fields.indexOf(field).takeIf { it >= 0 }

    private fun cellAt(row: TabularRow, index: Int?): String =
        if (index == null) "" else row.fields.getOrNull(index)?.trim().orEmpty()

    private fun cell(
        row: TabularRow,
        fields: List<MappedField>,
        field: MappedField,
    ): String? = cellAt(row, colIndex(fields, field)).ifEmpty { null }

    private fun isTotalRow(row: TabularRow, fields: List<MappedField>): String? {
        val nonempty = row.fields.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonempty.isEmpty()) return null
        val dateText = cell(row, fields, MappedField.DATE)
        if (dateText != null &&
            classifyMappedDate(dateText).kind != DateCellKind.INVALID
        ) {
            return null
        }
        val first = nonempty.first().lowercase()
        val joined = nonempty.joinToString(" ").lowercase()
        return when {
            Regex("""^(grand\s+)?net\s+total\b""").containsMatchIn(first) ||
                Regex("""^(grand\s+)?net\s+total\b""").containsMatchIn(joined) ->
                "Net Total row"
            Regex("""^(grand\s+)?sub\s*[- ]?total\b""").containsMatchIn(first) ||
                Regex("""^(grand\s+)?sub\s*[- ]?total\b""").containsMatchIn(joined) ->
                "Subtotal row"
            Regex("""^(grand\s+)?total\b""").containsMatchIn(first) ||
                Regex("""^(grand\s+)?total\b""").containsMatchIn(joined) ->
                "Total row"
            else -> null
        }
    }

    private fun isFootnoteRow(
        row: TabularRow,
        fields: List<MappedField>,
        seenData: Boolean,
    ): Boolean {
        val nonempty = row.fields.map { it.trim() }.filter { it.isNotEmpty() }
        if (nonempty.isEmpty()) return false
        val dateText = cell(row, fields, MappedField.DATE)
        if (dateText != null &&
            classifyMappedDate(dateText).kind != DateCellKind.INVALID
        ) {
            return false
        }
        val first = nonempty.first().lowercase()
        if (first.startsWith("*") || first.startsWith("#") ||
            first.startsWith("†") || first.startsWith("‡")
        ) {
            return true
        }
        if (Regex(
                """^(?:notes?|footnotes?|disclaimer|source|all amounts|""" +
                    """this report|figures? in|values in)\b""",
            ).containsMatchIn(first)
        ) {
            return true
        }
        return seenData && nonempty.size == 1
    }

    private fun wordKey(word: String): String =
        word.trim().replace(Regex("""\s+"""), " ").lowercase()

    private fun wordDisplay(word: String): String =
        word.trim().replace(Regex("""\s+"""), " ")

    private fun evaluate(
        data: TabularData,
        mapping: ColumnMapping,
        fromSaved: Boolean,
        savedFit: Boolean,
        knownInstrumentKeys: Set<String>,
    ): Evaluation {
        val errors = ErrorCollector()
        val warnings = mutableListOf<String>()
        val columns = data.headers
        if (mapping.columns.isNotEmpty() && mapping.columns != columns) {
            errors.add(
                "This column mapping was made for different columns. " +
                    "Match the columns again.",
            )
        }
        val fields: List<MappedField> = if (mapping.fields.size != columns.size) {
            errors.add("The column mapping does not cover every column in this file.")
            List(columns.size) { MappedField.IGNORE }
        } else {
            mapping.fields
        }
        val counts = fields.filter { it != MappedField.IGNORE }
            .groupingBy { it }.eachCount()
        for ((field, count) in counts) {
            if (field != MappedField.FEES && count > 1) {
                errors.add(
                    "The ${field.name.lowercase().replace('_', ' ')} meaning " +
                        "is given to more than one column.",
                )
            }
        }
        val dateCol = colIndex(fields, MappedField.DATE)
        val dateHeading = dateCol?.let { columns[it] } ?: "Date"
        val typeCol = colIndex(fields, MappedField.TYPE)
        val nameCol = colIndex(fields, MappedField.NAME)
        val isinCol = colIndex(fields, MappedField.ISIN)
        val tickerCol = colIndex(fields, MappedField.TICKER)
        val quantityCol = colIndex(fields, MappedField.QUANTITY)
        val buyQtyCol = colIndex(fields, MappedField.BUY_QUANTITY)
        val sellQtyCol = colIndex(fields, MappedField.SELL_QUANTITY)
        val priceCol = colIndex(fields, MappedField.PRICE)
        val amountCol = colIndex(fields, MappedField.AMOUNT)
        val feeCols = fields.indices.filter { fields[it] == MappedField.FEES }
        val sttCol = colIndex(fields, MappedField.STT)
        val allChargeCols = feeCols + listOfNotNull(sttCol)
        // Null = total+components question unanswered: no charge
        // column is summed until the user answers.
        val chosenChargeCols = chargeColumnsForChoice(
            fields, columns, mapping.chargesTotalChoice,
        )
        val chargeCols = chosenChargeCols ?: emptyList()

        val structuralQuestions = mutableListOf<MappingQuestion>()
        if (mapping.fileKind == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.KIND,
                "Choose the kind of holdings in this file: shares or ETFs, " +
                    "or mutual funds.",
                allowed = listOf("shares_etf", "mutual_fund"),
            )
        }
        if (dateCol == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.DATE_COLUMN, "Choose the Date column.",
            )
        }
        if (nameCol == null && isinCol == null && tickerCol == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.IDENTITY_COLUMN,
                "Choose a Name, ISIN or Ticker column.",
            )
        }
        if (priceCol == null && amountCol == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.PRICE_OR_AMOUNT,
                "Choose a Price or Amount column.",
            )
        }
        val accountName = mapping.accountName.trim()
        if (accountName.isEmpty()) {
            val accountCol = colIndex(fields, MappedField.ACCOUNT)
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.ACCOUNT_NAME,
                "Enter an account name.",
                // Homefolio rows can carry their own account/preamble
                // identity; the name only blocks when nothing else does.
                blocking = accountCol == null && data.preambleAccountMasked == null,
            )
        }
        // A mapped type column decides the source; otherwise the
        // user must choose (never inferred from signs or columns).
        val typeSource: TypeSource? = when {
            typeCol != null -> TypeSource.COLUMN
            mapping.typeSource != null && mapping.typeSource != TypeSource.COLUMN ->
                mapping.typeSource
            else -> null
        }
        if (typeSource == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.TYPE_SOURCE,
                "Choose how to tell a buy from a sell: the column that says " +
                    "buy or sell, the sign of the Quantity column, separate " +
                    "Buy and Sell quantity columns, or that all rows are purchases.",
                allowed = listOf("quantity_sign", "buy_sell_columns", "all_purchases"),
            )
        }
        if (typeSource == TypeSource.ALL_PURCHASES) {
            val saidIdx = columnThatSaysSell(data, fields)
            if (saidIdx != null) {
                warnings += "All rows are read as purchases, but column " +
                    "${quoted(columns[saidIdx])} says that some are sales. " +
                    "Match the columns again and choose Buy or Sell for it."
            }
        }
        if (typeSource == TypeSource.BUY_SELL_COLUMNS) {
            if (buyQtyCol == null || sellQtyCol == null) {
                structuralQuestions += MappingQuestion(
                    MappingQuestionKind.BUY_SELL_COLUMNS,
                    "Choose both a Buy quantity and a Sell quantity column.",
                )
            }
        } else if (quantityCol == null) {
            structuralQuestions += MappingQuestion(
                MappingQuestionKind.QUANTITY_COLUMN, "Choose the Quantity column.",
            )
        }

        // Row categories: empty / total / footnote first.
        val rowStates = mutableListOf<RowState>()
        var seenData = false
        for (row in data.rows) {
            val nonempty = row.fields.any { it.isNotBlank() }
            val total = if (nonempty) isTotalRow(row, fields) else null
            when {
                !nonempty -> rowStates += RowState(
                    row, RowDisposition.LEFT_OUT, "Empty row",
                )
                total != null -> rowStates += RowState(
                    row, RowDisposition.LEFT_OUT, total,
                )
                isFootnoteRow(row, fields, seenData) -> rowStates += RowState(
                    row, RowDisposition.LEFT_OUT, "Footnote",
                )
                else -> {
                    seenData = true
                    rowStates += RowState(row, RowDisposition.ACTIVE)
                }
            }
        }
        val leftReason = rowStates.associate { it.row.lineNumber to it.leftReason }

        // Order-status columns that would otherwise be ignored.
        val knownColumns = fields.indices
            .filter { fields[it] != MappedField.IGNORE }.toSet()
        val statusResult = detectStatusColumns(
            headings = columns,
            rows = data.rows.map { row ->
                StatusRow(
                    row.lineNumber, row.fields,
                    trade = leftReason[row.lineNumber] == null,
                )
            },
            knownColumns = knownColumns,
        )
        for (issue in statusResult.issues) {
            if (issue.kind == StatusIssueKind.MIXED &&
                !looksLikeStatusHeading(columns.getOrNull(issue.columnIndex))
            ) {
                val where = if (mapping.sourceFileKind == "excel") {
                    "Excel row ${issue.line}"
                } else {
                    "CSV line ${issue.line}"
                }
                errors.add(
                    "$where: column ${quoted(issue.columnLabel)} has a closed " +
                        "status next to other text in this cell " +
                        "(${quoted(issue.text)}). Use \"Match the columns " +
                        "yourself\" to say whether these rows are trades or left out.",
                )
            }
        }
        val statusColumns = (statusResult.columns +
            mapping.statusMeanings.keys.filter { it in columns.indices })
            .distinct().sorted()
        val statusQuestions = mutableListOf<MappingQuestion>()
        val statusMeaning = mutableMapOf<Pair<Int, String>, StatusMeaning?>()
        val effectiveStatusMeanings =
            mutableMapOf<Int, MutableMap<String, StatusMeaning>>()
        for (idx in statusColumns) {
            val heading = columns[idx]
            val wordCounts = linkedMapOf<String, Int>()
            val displays = mutableMapOf<String, String>()
            for (state in rowStates) {
                if (state.leftReason != null) continue
                val rawWord = cellAt(state.row, idx)
                if (rawWord.isEmpty()) continue
                val key = wordKey(rawWord)
                wordCounts[key] = (wordCounts[key] ?: 0) + 1
                displays.putIfAbsent(key, wordDisplay(rawWord))
            }
            val supplied = mapping.statusMeanings[idx].orEmpty()
                .entries.associate { wordKey(it.key) to it.value }
            // Supplied keys are normKey in our shape; also accept the
            // word-key form so hand-written answers still apply.
            val suppliedByNorm = mapping.statusMeanings[idx].orEmpty()
            for ((key, count) in wordCounts) {
                val display = displays.getValue(key)
                val suggested = statusWordSuggestion(display)
                var value: StatusMeaning? =
                    supplied[key] ?: suppliedByNorm[normKey(display)] ?: suggested
                if ((key in supplied || normKey(display) in suppliedByNorm) &&
                    fromSaved && suggested == StatusMeaning.LEAVE_OUT &&
                    value == StatusMeaning.USE
                ) {
                    // A saved "use" must never turn a closed word into
                    // a trade silently; ask again.
                    value = null
                }
                statusMeaning[idx to key] = value
                if (value == null) {
                    statusQuestions += MappingQuestion(
                        MappingQuestionKind.STATUS_WORD,
                        "Choose whether ${quoted(display)} in column " +
                            "${quoted(heading)} means use these rows or " +
                            "leave these rows out.",
                        columnIndex = idx,
                        word = display,
                        count = count,
                        suggested = suggested?.name?.lowercase(),
                        allowed = listOf("use", "leave_out"),
                    )
                } else {
                    effectiveStatusMeanings.getOrPut(idx) { mutableMapOf() }[
                        normKey(display)
                    ] = value
                    statusQuestions += MappingQuestion(
                        MappingQuestionKind.STATUS_WORD,
                        "Choose whether ${quoted(display)} in column " +
                            "${quoted(heading)} means use these rows or " +
                            "leave these rows out.",
                        columnIndex = idx,
                        word = display,
                        count = count,
                        blocking = false,
                        suggested = suggested?.name?.lowercase(),
                        value = value.name.lowercase(),
                        allowed = listOf("use", "leave_out"),
                    )
                }
            }
        }
        // Per-row status action.
        for (state in rowStates) {
            if (state.leftReason != null) continue
            var pending = false
            var skipReason: String? = null
            for (idx in statusColumns) {
                val rawWord = cellAt(state.row, idx)
                if (rawWord.isEmpty()) continue
                when (statusMeaning[idx to wordKey(rawWord)]) {
                    null -> pending = true
                    StatusMeaning.LEAVE_OUT ->
                        skipReason = "Order status: ${wordDisplay(rawWord)}"
                    StatusMeaning.USE -> Unit
                }
            }
            when {
                pending -> state.disposition = RowDisposition.STATUS_PENDING
                skipReason != null -> {
                    state.disposition = RowDisposition.STATUS_SKIP
                    state.leftReason = skipReason
                }
            }
        }
        val emptyStatusRows = sortedSetOf<Int>()
        for (idx in statusColumns) {
            val filled = rowStates
                .filter { leftReason[it.row.lineNumber] == null }
                .map { it.row.lineNumber to cellAt(it.row, idx).isNotEmpty() }
            if (filled.any { it.second } && filled.any { !it.second }) {
                filled.filter { !it.second }
                    .forEach { emptyStatusRows += it.first }
            }
        }
        if (emptyStatusRows.isNotEmpty()) {
            val word = if (mapping.sourceFileKind == "excel") "row" else "line"
            val shown = emptyStatusRows.take(10).joinToString()
            val rest = emptyStatusRows.size - 10
            warnings += "Status is empty on $word" +
                (if (emptyStatusRows.size != 1) "s" else "") + " $shown" +
                (if (rest > 0) " and $rest more" else "") +
                "; those rows were imported."
        }

        // Type-word questions.
        val wordQuestions = mutableListOf<MappingQuestion>()
        val wordMeaningByKey = mutableMapOf<String, WordMeaning?>()
        val effectiveWordMeanings = mutableMapOf<String, WordMeaning>()
        var restrictedPresent = false
        if (typeCol != null) {
            val wordCounts = linkedMapOf<String, Int>()
            val displays = mutableMapOf<String, String>()
            for (state in rowStates) {
                if (state.leftReason != null ||
                    state.disposition == RowDisposition.STATUS_PENDING ||
                    state.disposition == RowDisposition.STATUS_SKIP
                ) {
                    continue
                }
                val rawWord = cellAt(state.row, typeCol)
                if (rawWord.isEmpty()) continue
                val key = wordKey(rawWord)
                wordCounts[key] = (wordCounts[key] ?: 0) + 1
                displays.putIfAbsent(key, wordDisplay(rawWord))
            }
            val supplied = mapping.wordMeanings.entries
                .associate { wordKey(it.key) to it.value }
            for ((key, count) in wordCounts) {
                val display = displays.getValue(key)
                val restricted = typeWordRestricted(display)
                val suggested = suggestWordMeaning(display)
                var value: WordMeaning? =
                    supplied[key] ?: mapping.wordMeanings[normKey(display)] ?: suggested
                if (restricted) {
                    restrictedPresent = true
                    if (value != null && value != WordMeaning.LEAVE_OUT) {
                        errors.add(
                            "Type word ${quoted(display)} can only be left out; " +
                                "add it by hand under Holdings or as a " +
                                "corporate action.",
                        )
                        value = null
                    }
                }
                wordMeaningByKey[key] = value
                if (value == null) {
                    wordQuestions += MappingQuestion(
                        MappingQuestionKind.TYPE_WORD,
                        "Choose what the type word ${quoted(display)} means: " +
                            "Buy, Sell, or leave these rows out.",
                        columnIndex = typeCol,
                        word = display,
                        count = count,
                        suggested = suggested?.name?.lowercase(),
                        allowed = if (restricted) {
                            listOf("leave_out")
                        } else {
                            listOf("buy", "sell", "leave_out")
                        },
                        restricted = restricted,
                    )
                } else {
                    effectiveWordMeanings[normKey(display)] = value
                    wordQuestions += MappingQuestion(
                        MappingQuestionKind.TYPE_WORD,
                        "Choose what the type word ${quoted(display)} means: " +
                            "Buy, Sell, or leave these rows out.",
                        columnIndex = typeCol,
                        word = display,
                        count = count,
                        blocking = false,
                        suggested = suggested?.name?.lowercase(),
                        value = value.name.lowercase(),
                        allowed = if (restricted) {
                            listOf("leave_out")
                        } else {
                            listOf("buy", "sell", "leave_out")
                        },
                        restricted = restricted,
                    )
                }
            }
        }

        // Active rows and left-out counts.
        val leftOut = linkedMapOf<String, Int>()
        fun bump(reason: String) {
            leftOut[reason] = (leftOut[reason] ?: 0) + 1
        }
        for (state in rowStates) {
            when {
                state.leftReason != null &&
                    state.disposition == RowDisposition.LEFT_OUT ->
                    bump(state.leftReason!!)
                state.disposition == RowDisposition.STATUS_SKIP ->
                    bump(state.leftReason ?: "Order status left out")
                state.disposition == RowDisposition.STATUS_PENDING -> Unit
                typeCol != null -> {
                    val rawWord = cellAt(state.row, typeCol)
                    if (rawWord.isEmpty()) {
                        state.disposition = RowDisposition.BLANK_TYPE
                        errors.add(
                            "Row ${state.row.lineNumber}, ${columns[typeCol]}: " +
                                "the type is blank.",
                        )
                    } else {
                        when (val meaning = wordMeaningByKey[wordKey(rawWord)]) {
                            null -> state.disposition = RowDisposition.UNKNOWN_TYPE
                            WordMeaning.LEAVE_OUT -> {
                                state.disposition = RowDisposition.TYPE_LEAVE_OUT
                                state.leftReason = wordDisplay(rawWord)
                                bump(wordDisplay(rawWord))
                            }
                            else -> {
                                state.disposition = RowDisposition.ACTIVE
                                state.forcedMeaning = meaning
                            }
                        }
                    }
                }
                typeSource == null -> state.disposition = RowDisposition.UNKNOWN_TYPE
                else -> state.disposition = RowDisposition.ACTIVE
            }
        }
        // Very long cells in used columns block (cut before use).
        for (state in rowStates) {
            if (state.disposition != RowDisposition.ACTIVE) continue
            val longUsed = state.row.fields.indices.firstOrNull { idx ->
                idx < fields.size && fields[idx] != MappedField.IGNORE &&
                    state.row.fields[idx].length > MAX_MAPPED_FIELD_CHARS
            }
            if (longUsed != null) {
                errors.add(
                    "Row ${state.row.lineNumber}, ${columns[longUsed]}: the " +
                        "text has more than $MAX_MAPPED_FIELD_CHARS characters.",
                )
            }
        }

        // Date order over rows not already left out.
        val dateRows = rowStates.filter { state ->
            leftReason[state.row.lineNumber] == null &&
                state.disposition != RowDisposition.STATUS_SKIP &&
                state.disposition != RowDisposition.STATUS_PENDING &&
                state.disposition != RowDisposition.TYPE_LEAVE_OUT
        }.map { it.row }
        val dateResolution = resolveDateOrder(
            dateRows, dateCol, dateHeading, mapping.dateOrder,
            fromSaved = mapping.dateOrderFromSaved && fromSaved,
        )
        dateResolution.errors.forEach { errors.add(it) }
        val dateQuestions = if (dateResolution.questionNeeded) {
            listOf(
                MappingQuestion(
                    MappingQuestionKind.DATE_ORDER,
                    dateResolution.missing.firstOrNull()
                        ?: "Choose the date order for the $dateHeading column: " +
                        "day/month/year or month/day/year.",
                    columnIndex = dateCol,
                    blocking = dateResolution.questionValue == null,
                    value = dateResolution.questionValue?.name?.lowercase(),
                    allowed = listOf("dmy", "mdy"),
                ),
            )
        } else {
            emptyList()
        }

        // Instrument questions for name/ticker rows without an ISIN.
        val instrumentQuestions = mutableListOf<MappingQuestion>()
        val effectiveInstruments = mapping.instruments.toMutableMap()
        if (nameCol != null || tickerCol != null) {
            val questionRows = linkedMapOf<String, Triple<String, String, Int>>()
            for (state in rowStates) {
                if (state.disposition != RowDisposition.ACTIVE) continue
                val rowIsin = cellAt(state.row, isinCol).uppercase()
                if (rowIsin.isNotEmpty()) continue
                val rowTicker = cellAt(state.row, tickerCol).uppercase()
                val rowName = cellAt(state.row, nameCol)
                if (rowTicker.isEmpty() && rowName.isEmpty()) continue
                val source = if (rowTicker.isNotEmpty()) "ticker" else "name"
                val label = if (rowTicker.isNotEmpty()) rowTicker else rowName
                val keyCore = normKey(label)
                val key = if (keyCore.isNotEmpty()) {
                    "$source:$keyCore"
                } else {
                    "$source:raw:${label.lowercase()}"
                }
                val existing = questionRows[key]
                questionRows[key] = Triple(
                    label, source, (existing?.third ?: 0) + 1,
                )
            }
            for ((key, triple) in questionRows) {
                val (label, source, count) = triple
                val supplied = effectiveInstruments[key]
                var value: InstrumentAnswer? = when {
                    supplied != null &&
                        (!supplied.isin.isNullOrBlank() || supplied.existing) ->
                        supplied
                    !savedFit && mapping.fileKind != null &&
                        key in knownInstrumentKeys ->
                        InstrumentAnswer(
                            ticker = if (source == "ticker") label else null,
                            name = if (source == "name") label else null,
                            existing = true,
                        ).also { effectiveInstruments[key] = it }
                    else -> null
                }
                val rawIsin = value?.isin?.trim()?.uppercase().orEmpty()
                var blocking = false
                var message = "Choose the instrument for ${quoted(label)} " +
                    "or enter its ISIN."
                when {
                    value == null -> blocking = true
                    rawIsin.isNotEmpty() && rawIsin.length < 12 -> {
                        // Half-typed ISIN: keep it and ask for the rest.
                        value = value?.copy(isin = rawIsin)
                        value?.let { effectiveInstruments[key] = it }
                        blocking = true
                        message = "Enter the full 12-character ISIN for " +
                            "${quoted(label)} or choose a candidate."
                    }
                    rawIsin.isNotEmpty() -> {
                        if (!Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""").matches(rawIsin) ||
                            !isinCheckDigitOk(rawIsin)
                        ) {
                            errors.add(
                                "ISIN for ${quoted(label)}: ${quoted(rawIsin)} " +
                                    "isn't a valid ISIN.",
                            )
                        } else {
                            value = value?.copy(isin = rawIsin)
                            value?.let { effectiveInstruments[key] = it }
                        }
                    }
                    value?.existing != true -> blocking = true
                }
                instrumentQuestions += MappingQuestion(
                    MappingQuestionKind.INSTRUMENT,
                    message,
                    columnIndex = if (source == "ticker") tickerCol else nameCol,
                    word = label,
                    blocking = blocking,
                    count = count,
                    value = value?.isin,
                    key = key,
                )
            }
        }

        // Amount basis: inferred only when every fit row proves one
        // reading; otherwise asked (mapped.py:755-1046).
        val numberCache = mutableMapOf<String, MappedNumberResult>()
        fun number(raw: String): MappedNumberResult =
            numberCache.getOrPut(raw) { parseMappedNumber(raw) }
        fun qtyHasValue(raw: String): Boolean {
            if (raw.isBlank()) return false
            val parsed = number(raw.trim())
            return !(parsed.value != null && parsed.value.signum() == 0)
        }
        fun chargesValue(row: TabularRow): BigDecimal? {
            var sum = BigDecimal.ZERO
            var any = false
            for (idx in chargeCols) {
                val raw = cellAt(row, idx)
                if (raw.isEmpty()) continue
                any = true
                val parsed = number(raw)
                val value = parsed.value ?: return null
                if (value.signum() < 0 && !mapping.chargesAreCredits) return null
                sum += value
            }
            return if (any) sum else BigDecimal.ZERO
        }
        var negativeChargesSeen = false
        for (state in rowStates) {
            if (state.disposition != RowDisposition.ACTIVE) continue
            for (idx in allChargeCols) {
                val raw = cellAt(state.row, idx)
                if (raw.isEmpty()) continue
                val value = number(raw).value
                if (value != null && value.signum() < 0) negativeChargesSeen = true
            }
        }
        val hasChargeColumns = allChargeCols.isNotEmpty()
        val anyNonzeroCharge = rowStates.any { state ->
            state.disposition == RowDisposition.ACTIVE && chargeCols.any { idx ->
                val raw = cellAt(state.row, idx)
                raw.isNotEmpty() && (number(raw).value?.let { it.signum() != 0 } ?: true)
            }
        }
        val amountBasisNeeded = amountCol != null && hasChargeColumns && anyNonzeroCharge
        var amountBasis = mapping.amountBasis
        var basisError = false
        if (amountBasisNeeded && amountBasis == null) {
            data class FitRow(
                val row: TabularRow,
                val meaning: WordMeaning,
                val qty: BigDecimal,
                val price: BigDecimal,
                val amount: BigDecimal,
                val charges: BigDecimal,
            )
            val fitRows = mutableListOf<FitRow>()
            for (state in rowStates) {
                if (state.disposition != RowDisposition.ACTIVE) continue
                val row = state.row
                var meaning = state.forcedMeaning
                var qty: BigDecimal? = null
                if (meaning == null) {
                    when (typeSource) {
                        TypeSource.QUANTITY_SIGN -> {
                            val raw = cellAt(row, quantityCol)
                            val parsed = if (raw.isEmpty()) null else number(raw).value
                            if (parsed == null || parsed.signum() == 0) continue
                            meaning = if (parsed.signum() < 0) {
                                WordMeaning.SELL
                            } else {
                                WordMeaning.BUY
                            }
                            qty = parsed.abs()
                        }
                        TypeSource.BUY_SELL_COLUMNS -> {
                            val buyRaw = cellAt(row, buyQtyCol)
                            val sellRaw = cellAt(row, sellQtyCol)
                            val buyPresent = qtyHasValue(buyRaw)
                            val sellPresent = qtyHasValue(sellRaw)
                            if (buyPresent == sellPresent) continue
                            val parsed = number(if (buyPresent) buyRaw else sellRaw).value
                            if (parsed == null || parsed.signum() == 0) continue
                            if (buyPresent && parsed.signum() < 0) continue
                            meaning = if (buyPresent) WordMeaning.BUY else WordMeaning.SELL
                            qty = parsed.abs()
                        }
                        TypeSource.ALL_PURCHASES -> meaning = WordMeaning.BUY
                        else -> continue
                    }
                }
                if (qty == null) {
                    val raw = cellAt(row, quantityCol)
                    if (raw.isEmpty()) continue
                    val parsed = number(raw).value
                    if (parsed == null || parsed.signum() <= 0) continue
                    qty = parsed
                }
                val charges = chargesValue(row) ?: continue
                val priceRaw = cellAt(row, priceCol)
                val price = if (priceRaw.isEmpty()) {
                    null
                } else {
                    number(priceRaw).value?.abs()
                }
                val amountRaw = cellAt(row, amountCol)
                val amount = if (amountRaw.isEmpty()) null else number(amountRaw).value
                if (amount == null || price == null || meaning == null) continue
                fitRows += FitRow(row, meaning, qty, price, amount, charges)
            }
            if (fitRows.isNotEmpty()) {
                val salesNegative = negativeSalesConvention(
                    fitRows.map { Triple(it.meaning, it.amount as BigDecimal?, it.charges) },
                )
                fun fits(fit: FitRow, basis: AmountBasis): Boolean {
                    val tol = roundingTolerance(fit.qty, fit.price)
                    val readings = setOf(
                        tradeForBasis(fit.meaning, fit.amount, fit.charges, basis, false),
                        tradeForBasis(
                            fit.meaning, fit.amount, fit.charges, basis, salesNegative,
                        ),
                    )
                    return readings.any { trade ->
                        tradeMatchesPrice(
                            fit.meaning, fit.qty, fit.price, trade, tol,
                            mapping.fileKind == MappedFileKind.MUTUAL_FUND,
                        )
                    }
                }
                val rowFits = fitRows.map {
                    Triple(it, fits(it, AmountBasis.BEFORE_CHARGES),
                        fits(it, AmountBasis.AFTER_CHARGES))
                }
                val allBefore = rowFits.all { it.second }
                val allAfter = rowFits.all { it.third }
                when {
                    allBefore && !allAfter -> amountBasis = AmountBasis.BEFORE_CHARGES
                    allAfter && !allBefore -> amountBasis = AmountBasis.AFTER_CHARGES
                    allBefore && allAfter -> amountBasis = null
                    else -> {
                        val neither = rowFits.filter { !it.second && !it.third }
                            .map { it.first }
                        val pool = neither.ifEmpty { fitRows }
                        fun misfit(fit: FitRow): BigDecimal {
                            val expected = fit.qty * fit.price
                            return minOf(
                                (tradeForBasis(
                                    fit.meaning, fit.amount, fit.charges,
                                    AmountBasis.BEFORE_CHARGES, false,
                                ) - expected).abs(),
                                (tradeForBasis(
                                    fit.meaning, fit.amount, fit.charges,
                                    AmountBasis.AFTER_CHARGES, false,
                                ) - expected).abs(),
                            )
                        }
                        val bad = pool.maxByOrNull { misfit(it) }!!
                        val expected = bad.qty * bad.price
                        errors.add(
                            "Row ${bad.row.lineNumber}, " +
                                "${amountCol?.let { columns[it] } ?: "Amount"}: " +
                                "${quoted(cellAt(bad.row, amountCol))} doesn't match " +
                                "${quantityCol?.let { columns[it] } ?: "Quantity"} × " +
                                "${priceCol?.let { columns[it] } ?: "Price"} " +
                                "(${plainDec(bad.qty)} × ${plainDec(bad.price)} = " +
                                "${moneyText(expected)}). Before charges it reads " +
                                "${moneyText(bad.amount.abs())}; after charges it " +
                                "reads ${moneyText(tradeForBasis(bad.meaning, bad.amount, bad.charges, AmountBasis.AFTER_CHARGES, salesNegative))}. " +
                                "Check which column is Quantity, Price and Amount, " +
                                "or choose the amount basis. For a fund purchase, " +
                                "a little more than Units × NAV by stamp duty " +
                                "(0.005%) is allowed.",
                        )
                        basisError = true
                        amountBasis = null
                    }
                }
            }
        }
        val amountQuestions = if (amountBasisNeeded) {
            listOf(
                MappingQuestion(
                    MappingQuestionKind.AMOUNT_BASIS,
                    "Choose whether the Amount column is before charges or " +
                        "after charges.",
                    columnIndex = amountCol,
                    blocking = amountBasis == null,
                    value = amountBasis?.name?.lowercase(),
                    allowed = listOf("before_charges", "after_charges"),
                ),
            )
        } else {
            emptyList()
        }
        val chargesQuestions = if (hasChargeColumns) {
            listOfNotNull(
                if (chosenChargeCols == null) {
                    MappingQuestion(
                        MappingQuestionKind.CHARGES_TOTAL,
                        "This file has a total charges column beside " +
                            "charge component columns. Is the total the " +
                            "sum of the components, or in addition to " +
                            "them? Charges stay unknown until answered.",
                        allowed = listOf("total", "components", "sum"),
                    )
                } else {
                    null
                },
            ) + listOf(
                MappingQuestion(
                    MappingQuestionKind.CHARGES_CREDITS,
                    if (negativeChargesSeen && !mapping.chargesAreCredits) {
                        "Negative Fees or STT values are an error unless " +
                            "they are credits."
                    } else {
                        "Are negative Fees or STT values credits?"
                    },
                    blocking = false,
                    value = mapping.chargesAreCredits.toString(),
                    allowed = listOf("true", "false"),
                ),
            )
        } else {
            emptyList()
        }

        // Row-level errors over active rows (numbers, blanks, dates).
        val rowErrors = mutableMapOf<Int, MutableList<String>>()
        fun rowError(row: TabularRow, message: String) {
            rowErrors.getOrPut(row.lineNumber) { mutableListOf() } += message
            errors.add(message)
        }
        val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        for (state in rowStates) {
            if (state.disposition != RowDisposition.ACTIVE) continue
            val row = state.row
            val n = row.lineNumber
            // Quantity by type source.
            when {
                state.forcedMeaning != null || typeSource == TypeSource.ALL_PURCHASES -> {
                    val raw = cellAt(row, quantityCol)
                    val heading = quantityCol?.let { columns[it] } ?: "Quantity"
                    if (quantityCol != null) {
                        if (raw.isEmpty()) {
                            rowError(row, "Row $n, $heading: the quantity is blank.")
                        } else {
                            val parsed = number(raw)
                            if (parsed.value == null) {
                                rowError(
                                    row,
                                    "Row $n, $heading: ${quoted(raw)} " +
                                        "${numberErrorMessage(parsed.error)}.",
                                )
                            } else if (parsed.value.signum() <= 0) {
                                rowError(
                                    row,
                                    "Row $n, $heading: the quantity must be " +
                                        "greater than zero. Use the sign of " +
                                        "Quantity for sells, or separate Buy " +
                                        "and Sell columns.",
                                )
                            }
                        }
                    }
                }
                typeSource == TypeSource.QUANTITY_SIGN -> {
                    val raw = cellAt(row, quantityCol)
                    val heading = quantityCol?.let { columns[it] } ?: "Quantity"
                    if (raw.isEmpty()) {
                        rowError(row, "Row $n, $heading: the quantity is blank.")
                    } else {
                        val parsed = number(raw)
                        if (parsed.value == null) {
                            rowError(
                                row,
                                "Row $n, $heading: ${quoted(raw)} " +
                                    "${numberErrorMessage(parsed.error)}.",
                            )
                        } else if (parsed.value.signum() == 0) {
                            rowError(
                                row,
                                "Row $n, $heading: the quantity must not be zero.",
                            )
                        }
                    }
                }
                typeSource == TypeSource.BUY_SELL_COLUMNS -> {
                    val buyHeading = buyQtyCol?.let { columns[it] } ?: "Buy quantity"
                    val sellHeading = sellQtyCol?.let { columns[it] } ?: "Sell quantity"
                    val buyRaw = cellAt(row, buyQtyCol)
                    val sellRaw = cellAt(row, sellQtyCol)
                    val buyPresent = qtyHasValue(buyRaw)
                    val sellPresent = qtyHasValue(sellRaw)
                    when {
                        buyPresent && sellPresent -> rowError(
                            row,
                            "Row $n, $buyHeading and $sellHeading: fill in " +
                                "the buy quantity or the sell quantity, not both.",
                        )
                        !buyPresent && !sellPresent -> rowError(
                            row,
                            "Row $n, $buyHeading and $sellHeading: both " +
                                "quantities are blank.",
                        )
                        buyPresent -> {
                            val parsed = number(buyRaw)
                            when {
                                parsed.value == null -> rowError(
                                    row,
                                    "Row $n, $buyHeading: ${quoted(buyRaw)} " +
                                        "${numberErrorMessage(parsed.error)}.",
                                )
                                parsed.value.signum() < 0 -> rowError(
                                    row,
                                    "Row $n, $buyHeading: ${quoted(buyRaw)} is " +
                                        "negative; a buy quantity can't be negative.",
                                )
                                parsed.value.signum() == 0 -> rowError(
                                    row,
                                    "Row $n, $buyHeading: the quantity must " +
                                        "be greater than zero.",
                                )
                            }
                        }
                        else -> {
                            val parsed = number(sellRaw)
                            if (parsed.value == null) {
                                rowError(
                                    row,
                                    "Row $n, $sellHeading: ${quoted(sellRaw)} " +
                                        "${numberErrorMessage(parsed.error)}.",
                                )
                            } else if (parsed.value.signum() == 0) {
                                rowError(
                                    row,
                                    "Row $n, $sellHeading: the quantity must " +
                                        "be greater than zero.",
                                )
                            }
                        }
                    }
                }
                else -> Unit
            }
            // Date blank / future (invalid already reported by resolve).
            if (dateCol != null) {
                val rawDate = cellAt(row, dateCol)
                if (rawDate.isEmpty()) {
                    rowError(row, "Row $n, $dateHeading: the date is blank.")
                } else {
                    val classified = classifyMappedDate(rawDate)
                    val tradeDate = dateForOrder(classified, dateResolution.order)
                    if (tradeDate != null && tradeDate > today) {
                        rowError(
                            row,
                            "Row $n, $dateHeading: the trade date can't be " +
                                "after today.",
                        )
                    }
                }
            }
            // Fees and STT.
            for (idx in chargeCols) {
                val raw = cellAt(row, idx)
                if (raw.isEmpty()) continue
                val parsed = number(raw)
                when {
                    parsed.value == null -> rowError(
                        row,
                        "Row $n, ${columns[idx]}: ${quoted(raw)} " +
                            "${numberErrorMessage(parsed.error)}.",
                    )
                    parsed.value.signum() < 0 && !mapping.chargesAreCredits ->
                        rowError(
                            row,
                            "Row $n, ${columns[idx]}: ${quoted(raw)} is a " +
                                "negative charge. Tick \"Negative charges " +
                                "are credits\" if it is a credit.",
                        )
                }
            }
            // Price / amount numbers and presence.
            var pricePresent = false
            var amountPresent = false
            if (priceCol != null) {
                val raw = cellAt(row, priceCol)
                if (raw.isNotEmpty()) {
                    val parsed = number(raw)
                    if (parsed.value == null) {
                        rowError(
                            row,
                            "Row $n, ${columns[priceCol]}: ${quoted(raw)} " +
                                "${numberErrorMessage(parsed.error)}.",
                        )
                    } else {
                        pricePresent = true
                    }
                }
            }
            if (amountCol != null) {
                val raw = cellAt(row, amountCol)
                if (raw.isNotEmpty()) {
                    val parsed = number(raw)
                    if (parsed.value == null) {
                        rowError(
                            row,
                            "Row $n, ${columns[amountCol]}: ${quoted(raw)} " +
                                "${numberErrorMessage(parsed.error)}.",
                        )
                    } else {
                        amountPresent = true
                    }
                }
            }
            if ((priceCol != null || amountCol != null) &&
                !pricePresent && !amountPresent
            ) {
                val heading = amountCol?.let { columns[it] }
                    ?: priceCol?.let { columns[it] } ?: "Amount"
                rowError(row, "Row $n, $heading: enter a price or an amount.")
            }
            // Identity.
            val rowIsin = cellAt(row, isinCol).uppercase()
            if (rowIsin.isNotEmpty()) {
                if (!Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""").matches(rowIsin) ||
                    !isinCheckDigitOk(rowIsin)
                ) {
                    rowError(
                        row,
                        "Row $n, ${isinCol?.let { columns[it] } ?: "ISIN"}: " +
                            "${quoted(rowIsin)} isn't a valid ISIN.",
                    )
                }
            } else if ((nameCol != null || tickerCol != null || isinCol != null) &&
                cellAt(row, nameCol).isEmpty() && cellAt(row, tickerCol).isEmpty()
            ) {
                val heading = tickerCol?.let { columns[it] }
                    ?: nameCol?.let { columns[it] } ?: "Name"
                rowError(row, "Row $n, $heading: enter a ticker, name or ISIN.")
            }
        }

        // Warnings: left-out summary, restricted, NPS, saved.
        val totalLeft = leftOut.values.sum()
        if (totalLeft > 0) {
            warnings += "Left out $totalLeft row" +
                (if (totalLeft == 1) "" else "s") + ": " +
                leftOut.entries.joinToString {
                    "${it.key} (${it.value} row${if (it.value == 1) "" else "s"})"
                } + "."
        }
        if (restrictedPresent) {
            warnings += "Switches, dividends, bonuses and splits are not " +
                "imported as transactions. Add switches and dividends by " +
                "hand, and bonuses or splits as corporate actions."
        }
        npsNotice(columns)?.let { warnings += it }
        if (fromSaved) warnings += "Used the saved column mapping for these columns."
        if (basisError) {
            warnings += "The amount basis could not be proven from " +
                "Quantity × Price; check the Amount column."
        }

        val effectiveMapping = mapping.copy(
            fields = fields,
            columns = columns,
            accountName = accountName,
            typeSource = typeSource,
            wordMeanings = effectiveWordMeanings,
            statusMeanings = effectiveStatusMeanings,
            dateOrder = dateResolution.order,
            amountBasis = amountBasis,
            instruments = effectiveInstruments,
            usedSavedMapping = fromSaved,
            dateOrderFromSaved = mapping.dateOrderFromSaved && fromSaved,
        )
        val questions = structuralQuestions + statusQuestions + wordQuestions +
            dateQuestions + instrumentQuestions + amountQuestions + chargesQuestions
        return Evaluation(
            fields = fields,
            typeSource = typeSource,
            effectiveMapping = effectiveMapping,
            questions = questions,
            errors = errors,
            warnings = warnings,
            leftOut = leftOut,
            rowStates = rowStates,
            rowErrors = rowErrors,
            dateResolution = dateResolution,
            amountBasisNeeded = amountBasisNeeded,
            negativeChargesSeen = negativeChargesSeen,
        )
    }

    private fun plainDec(value: BigDecimal): String =
        if (value.signum() == 0) {
            "0"
        } else {
            value.stripTrailingZeros().toPlainString()
        }

    private fun moneyText(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_EVEN).toPlainString()

    /** Chavanni final tolerance for qty x price vs amount. */
    private fun amountTolerance(qty: BigDecimal, price: BigDecimal): BigDecimal =
        qty * BigDecimal("0.00005") + price * BigDecimal("0.0005") +
            BigDecimal("0.01")

    /** Rounding tolerance from the price's printed precision. */
    private fun roundingTolerance(qty: BigDecimal, price: BigDecimal): BigDecimal {
        val step = BigDecimal.ONE.scaleByPowerOfTen(-price.scale())
        return qty * step / BigDecimal(2) + BigDecimal("0.01")
    }

    private fun tradeForBasis(
        meaning: WordMeaning,
        amount: BigDecimal,
        charges: BigDecimal,
        basis: AmountBasis?,
        salesNegative: Boolean,
    ): BigDecimal {
        if (basis != AmountBasis.AFTER_CHARGES) return amount.abs()
        if (meaning == WordMeaning.BUY) return amount.abs() - charges
        if (salesNegative && amount.signum() < 0) return amount.abs() + charges
        return if (amount + charges > BigDecimal.ZERO) {
            amount + charges
        } else {
            amount.abs() + charges
        }
    }

    private fun tradeMatchesPrice(
        meaning: WordMeaning,
        qty: BigDecimal,
        price: BigDecimal,
        trade: BigDecimal,
        tolerance: BigDecimal,
        isMutualFund: Boolean,
    ): Boolean {
        val expected = qty * price
        if ((trade - expected).abs() <= tolerance) return true
        return isMutualFund && meaning == WordMeaning.BUY &&
            trade >= expected &&
            trade <= expected + expected * BigDecimal("0.00005") + tolerance
    }

    /**
     * Whether negative sale amounts are the file's gross convention:
     * at least two sales, every sale amount negative, and one sale
     * bigger than its charges (`_negative_sales_convention`).
     */
    private fun negativeSalesConvention(
        rows: List<Triple<WordMeaning?, BigDecimal?, BigDecimal>>,
    ): Boolean {
        val sales = rows.filter { it.first == WordMeaning.SELL && it.second != null }
        return sales.size >= 2 &&
            sales.all { it.second!!.signum() < 0 } &&
            sales.any { it.second!!.abs() > it.third }
    }

    /**
     * Questions/errors/left-out counts for the mapping panel.
     * [knownInstrumentKeys] are exact catalogue matches the app
     * layer found ("ticker:RELIANCE" / "name:relianceindustries");
     * without them every name/ticker instrument is a question, as
     * in Chavanni without a catalogue hit.
     */
    fun analyze(
        data: TabularData,
        mapping: ColumnMapping,
        fromSaved: Boolean = mapping.usedSavedMapping,
        savedFit: Boolean = false,
        knownInstrumentKeys: Set<String> = emptySet(),
    ): MappingAnalysis {
        val evaluation = evaluate(data, mapping, fromSaved, savedFit, knownInstrumentKeys)
        val sampleRows = evaluation.rowStates
            .filter { it.disposition == RowDisposition.ACTIVE }
            .take(5).map { it.row.fields }
            .ifEmpty { data.rows.take(5).map { it.fields } }
        return MappingAnalysis(
            columns = data.headers,
            mapping = evaluation.effectiveMapping,
            questions = evaluation.questions,
            errors = evaluation.errors.items,
            leftOut = evaluation.leftOut,
            sampleRows = sampleRows,
            warnings = evaluation.warnings,
            errorCount = evaluation.errors.total,
            usedSavedMapping = fromSaved,
        )
    }

    /**
     * Parse a table with [mapping]. Unanswered questions keep rows
     * as needs-review with the unknown value null; leave-out rows
     * are skipped and counted. Nothing is guessed: an ambiguous
     * date stays dateless, an unknown type word stays untyped, an
     * ambiguous number stays unknown.
     */
    fun parse(data: TabularData, mapping: ColumnMapping): ParseResult =
        parseInternal(data, mapping, fromSaved = mapping.usedSavedMapping, savedFit = false)

    internal fun parseInternal(
        data: TabularData,
        mapping: ColumnMapping,
        fromSaved: Boolean,
        savedFit: Boolean,
    ): ParseResult {
        require(mapping.fields.size == data.headers.size) {
            "Column mapping has ${mapping.fields.size} columns but the " +
                "file has ${data.headers.size}"
        }
        val evaluation = evaluate(data, mapping, fromSaved, savedFit, emptySet())
        val effective = evaluation.effectiveMapping
        val fields = evaluation.fields
        val typeSource = evaluation.typeSource
        val warnings = (data.warnings + evaluation.warnings).toMutableList()
        evaluation.errors.items.forEach { warnings += "Column matching error: $it" }
        if (evaluation.errors.total > evaluation.errors.items.size) {
            warnings += "... and ${evaluation.errors.total - evaluation.errors.items.size} " +
                "more column matching error(s)."
        }
        if (effective.fileKind == null) {
            warnings += "Kind of holdings not chosen (shares/ETFs or mutual " +
                "funds); verify in review."
        }
        // No currency field in the mapping: a currency column naming
        // anything but INR must not be silently read as rupees.
        val currencyIdx = data.headers.indexOfFirst {
            it.lowercase().contains("curr")
        }
        if (currencyIdx >= 0) {
            val foreign = data.rows.mapNotNull {
                it.fields.getOrNull(currencyIdx)?.trim()?.uppercase()
            }.filter { it.isNotEmpty() && it != "INR" && it != "RS" && it != "₹" }
                .distinct()
            if (foreign.isNotEmpty()) {
                warnings += "File names currency ${foreign.joinToString()} but " +
                    "mapped amounts are read as INR - verify in review; " +
                    "foreign-currency rows need manual classification"
            }
        }

        fun number(raw: String?): MappedNumberResult =
            if (raw.isNullOrBlank()) {
                MappedNumberResult(null, "blank")
            } else {
                parseMappedNumber(raw)
            }
        fun qtyHasValue(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            val parsed = parseMappedNumber(raw)
            return !(parsed.value != null && parsed.value.signum() == 0)
        }
        // Meaning/quantity/amount/charges per parseable row, first
        // pass so the negative-sales convention can be proven.
        data class Record(
            val state: RowState,
            val meaning: WordMeaning?,
            val quantity: BigDecimal?,
            val rawAmount: BigDecimal?,
            val charges: BigDecimal?,
            val rowWarnings: MutableList<String>,
        )
        val records = mutableListOf<Record>()
        var extraSkipped = 0
        for (state in evaluation.rowStates) {
            if (state.disposition == RowDisposition.LEFT_OUT ||
                state.disposition == RowDisposition.STATUS_SKIP ||
                state.disposition == RowDisposition.TYPE_LEAVE_OUT
            ) {
                continue
            }
            val row = state.row
            val rowWarnings = row.repairWarnings.toMutableList()
            evaluation.rowErrors[row.lineNumber]?.let { rowWarnings += it }
            if (state.disposition == RowDisposition.STATUS_PENDING) {
                rowWarnings += "Order status not recognised; verify in review"
            }
            val rawType = cell(row, fields, MappedField.TYPE)
            var meaning: WordMeaning? = state.forcedMeaning
            var quantity: BigDecimal? = null
            when (typeSource) {
                TypeSource.COLUMN -> {
                    if (meaning == null && rawType != null) {
                        meaning = effective.wordMeanings[normKey(rawType)]
                            ?: suggestWordMeaning(rawType)
                        // A restricted word (switch/dividend/bonus/
                        // split) suggested LEAVE_OUT stays LEAVE_OUT
                        // and is skipped below, even on a
                        // status-pending row evaluation could not
                        // disposition; nulling it kept the row as
                        // needs-review instead of leaving it out.
                    }
                    if (meaning == null) {
                        rowWarnings += "Type word " +
                            "${quoted(rawType.orEmpty())} not recognised; " +
                            "classify manually in review"
                    }
                    val parsed = number(cell(row, fields, MappedField.QUANTITY))
                    quantity = parsed.value?.takeIf { it.signum() > 0 }
                }
                TypeSource.QUANTITY_SIGN -> {
                    val parsed = number(cell(row, fields, MappedField.QUANTITY))
                    meaning = when {
                        parsed.value == null -> null
                        parsed.value.signum() > 0 -> WordMeaning.BUY
                        parsed.value.signum() < 0 -> WordMeaning.SELL
                        else -> null
                    }
                    quantity = parsed.value?.abs()?.takeIf { it.signum() > 0 }
                }
                TypeSource.BUY_SELL_COLUMNS -> {
                    val buyRaw = cell(row, fields, MappedField.BUY_QUANTITY)
                    val sellRaw = cell(row, fields, MappedField.SELL_QUANTITY)
                    val buyPresent = qtyHasValue(buyRaw)
                    val sellPresent = qtyHasValue(sellRaw)
                    when {
                        buyPresent && !sellPresent -> {
                            val parsed = number(buyRaw)
                            if (parsed.value != null && parsed.value.signum() > 0) {
                                meaning = WordMeaning.BUY
                                quantity = parsed.value
                            }
                        }
                        sellPresent && !buyPresent -> {
                            val parsed = number(sellRaw)
                            if (parsed.value != null && parsed.value.signum() != 0) {
                                meaning = WordMeaning.SELL
                                quantity = parsed.value.abs()
                            }
                        }
                        else -> meaning = null
                    }
                }
                TypeSource.ALL_PURCHASES -> {
                    meaning = WordMeaning.BUY
                    val parsed = number(cell(row, fields, MappedField.QUANTITY))
                    quantity = parsed.value?.takeIf { it.signum() > 0 }
                }
                null -> {
                    rowWarnings += "Buy/sell source not chosen; classify " +
                        "manually in review"
                    val parsed = number(cell(row, fields, MappedField.QUANTITY))
                    quantity = parsed.value?.takeIf { it.signum() > 0 }
                }
            }
            if (meaning == WordMeaning.LEAVE_OUT) {
                // Restricted/leave-out words on rows evaluation could
                // not classify (pending status) still never import.
                extraSkipped++
                warnings += "Left out row ${row.lineNumber}: type " +
                    "${quoted(cell(row, fields, MappedField.TYPE).orEmpty())} " +
                    "is left out."
                continue
            }
            // Charges: signed sum when credits are answered, else a
            // negative or unreadable charge makes charges unknown.
            // Total+components unanswered: charges unknown, warned.
            val chosenCols = chargeColumnsForChoice(
                fields, data.headers, effective.chargesTotalChoice,
            )
            if (chosenCols == null) {
                rowWarnings += "Total charges column beside charge " +
                    "components; charges question unanswered - charges " +
                    "are unknown (null), not counted twice"
            }
            val chargeCols = chosenCols ?: emptyList()
            var charges: BigDecimal? =
                if (chosenCols == null || chargeCols.isEmpty()) null else BigDecimal.ZERO
            for (idx in chargeCols) {
                val raw = row.fields.getOrNull(idx)?.trim().orEmpty()
                if (raw.isEmpty()) continue
                val parsed = parseMappedNumber(raw)
                when {
                    parsed.value == null -> charges = null
                    parsed.value.signum() < 0 && !effective.chargesAreCredits ->
                        charges = null
                    else -> charges = charges?.plus(parsed.value)
                }
            }
            val rawAmount = number(cell(row, fields, MappedField.AMOUNT)).value
            records += Record(state, meaning, quantity, rawAmount, charges, rowWarnings)
        }
        val salesNegative = negativeSalesConvention(
            records.map {
                Triple(it.meaning, it.rawAmount, it.charges ?: BigDecimal.ZERO)
            },
        )

        val transactions = mutableListOf<ParsedTransaction>()
        for (record in records) {
            val row = record.state.row
            val rowWarnings = record.rowWarnings
            val meaning = record.meaning
            val quantity = record.quantity
            val charges = record.charges
            // A zero/negative price is unknown, never a real price:
            // storing it would fabricate a zero amount/cost.
            val rawPrice = number(cell(row, fields, MappedField.PRICE)).value
            var price = rawPrice?.takeIf { it.signum() > 0 }
            if (rawPrice != null && price == null) {
                rowWarnings += "Price is zero or negative; treated as unknown - verify in review"
            }
            var amount: BigDecimal? = null
            if (record.rawAmount != null && meaning != null) {
                val basis = if (evaluation.amountBasisNeeded) {
                    effective.amountBasis
                } else {
                    null
                }
                if (evaluation.amountBasisNeeded && basis == null) {
                    amount = record.rawAmount.abs()
                    rowWarnings += "Amount basis not chosen (before or after " +
                        "charges); amount stored as printed - verify in review"
                } else {
                    // With a price, the reading that matches qty x price
                    // wins; otherwise the proven negative-sales
                    // convention decides (mapped.py:1559-1594).
                    val main = tradeForBasis(
                        meaning, record.rawAmount, charges ?: BigDecimal.ZERO,
                        basis, salesNegative = false,
                    )
                    val negativeReading = tradeForBasis(
                        meaning, record.rawAmount, charges ?: BigDecimal.ZERO,
                        basis, salesNegative = true,
                    )
                    amount = if (price != null && quantity != null) {
                        val tol = amountTolerance(quantity, price)
                        val mainOk = tradeMatchesPrice(
                            meaning, quantity, price, main, tol,
                            effective.fileKind == MappedFileKind.MUTUAL_FUND,
                        )
                        val negativeOk = tradeMatchesPrice(
                            meaning, quantity, price, negativeReading, tol,
                            effective.fileKind == MappedFileKind.MUTUAL_FUND,
                        )
                        when {
                            negativeOk && !mainOk -> negativeReading
                            mainOk && !negativeOk -> main
                            salesNegative -> negativeReading
                            else -> main
                        }
                    } else if (salesNegative) {
                        negativeReading
                    } else {
                        main
                    }
                    if (amount.signum() < 0) {
                        rowWarnings += "Amount gives a negative trade value " +
                            "after charges; treated as unknown - verify in review"
                        amount = null
                    }
                }
            } else if (record.rawAmount != null) {
                amount = record.rawAmount.abs()
            }
            // The stated amount is already 15/8-bounded, so an
            // out-of-range amount here was derived by the basis
            // conversion (stated +/- charges): bound it the same
            // way, null+warn, instead of storing it.
            if (amount != null && numberOutOfRange(amount)) {
                rowWarnings += "Amount derived after charges is out " +
                    "of range (at most $MAX_INTEGER_DIGITS digits " +
                    "before the decimal point and " +
                    "$MAX_DECIMAL_PLACES decimal places); amount " +
                    "left unknown - verify in review"
                amount = null
            }
            // Derive the missing side of qty x price = amount, and
            // name a mismatch instead of storing both silently.
            if (quantity != null && price != null) {
                val gross = quantity * price
                if (amount == null && record.rawAmount == null) {
                    // mapped.py:1829-1831 bounds the derived amount
                    // (check_event_decimal_bounds); here null+warn.
                    val derivedAmount =
                        gross.setScale(2, RoundingMode.HALF_EVEN)
                    if (numberOutOfRange(derivedAmount)) {
                        rowWarnings += "Amount derived from quantity x " +
                            "price is out of range (at most " +
                            "$MAX_INTEGER_DIGITS digits before the " +
                            "decimal point and $MAX_DECIMAL_PLACES " +
                            "decimal places); amount left unknown - " +
                            "verify in review"
                    } else {
                        amount = derivedAmount
                        rowWarnings += "Amount derived from quantity x price"
                    }
                } else if (amount != null && meaning != null) {
                    val tol = amountTolerance(quantity, price)
                    if (!tradeMatchesPrice(
                            meaning, quantity, price, amount, tol,
                            effective.fileKind == MappedFileKind.MUTUAL_FUND,
                        )
                    ) {
                        rowWarnings += "Amount does not match quantity x " +
                            "price; verify quantity, price and amount columns " +
                            "in review"
                    }
                }
            } else if (quantity != null && price == null && amount != null &&
                quantity.signum() > 0
            ) {
                val derived = try {
                    amount.divide(quantity, 8, RoundingMode.HALF_UP)
                } catch (e: ArithmeticException) {
                    null
                }
                if (derived != null && derived.signum() == 0 && amount.signum() > 0) {
                    rowWarnings += "Price would round to zero; check the " +
                        "quantity and amount in review"
                } else if (derived != null && numberOutOfRange(derived)) {
                    // mapped.py:1808-1815 bounds the derived price
                    // (check_event_decimal_bounds); here null+warn.
                    rowWarnings += "Price derived from amount / " +
                        "quantity is out of range (at most " +
                        "$MAX_INTEGER_DIGITS digits before the " +
                        "decimal point and $MAX_DECIMAL_PLACES " +
                        "decimal places); price left unknown - " +
                        "verify in review"
                } else if (derived != null) {
                    price = derived
                    rowWarnings += "Price derived from amount / quantity"
                }
            }

            val isinRaw = cell(row, fields, MappedField.ISIN)?.uppercase()
            val answerKey = run {
                val ticker0 = cell(row, fields, MappedField.TICKER)?.uppercase()
                val name0 = cell(row, fields, MappedField.NAME)
                when {
                    isinRaw != null -> null
                    !ticker0.isNullOrEmpty() -> "ticker:${normKey(ticker0)}"
                    !name0.isNullOrEmpty() -> "name:${normKey(name0)}"
                    else -> null
                }
            }
            val answer = answerKey?.let { effective.instruments[it] }
            val answerIsin = answer?.isin?.trim()?.uppercase()
                ?.takeIf {
                    Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""").matches(it) &&
                        isinCheckDigitOk(it)
                }
            val isin = (isinRaw ?: answerIsin)?.takeIf { code ->
                Regex("""^[A-Z]{2}[A-Z0-9]{9}[0-9]$""").matches(code) &&
                    isinCheckDigitOk(code)
            }
            if (isinRaw != null && isin == null) {
                rowWarnings += "ISIN ${quoted(isinRaw)} is not a valid ISIN; ignored"
            }
            val name = cell(row, fields, MappedField.NAME) ?: answer?.name
            val ticker = cell(row, fields, MappedField.TICKER)?.uppercase()
                ?: answer?.ticker?.uppercase()
            val (kind, refusal) = instrumentKindForRow(
                isin = isin, name = name, ticker = ticker,
                fileKind = effective.fileKind,
            )
            if (refusal != null) {
                rowWarnings += "Row $refusal; classify manually in review"
            }
            val isMf = effective.fileKind == MappedFileKind.MUTUAL_FUND ||
                (effective.fileKind == null && isFundIsin(isin) &&
                    !looksLikeEtf(name, ticker))
            val type = when (meaning) {
                WordMeaning.BUY -> if (isMf) TxType.PURCHASE else TxType.BUY
                WordMeaning.SELL -> if (isMf) TxType.REDEMPTION else TxType.SELL
                else -> null
            }
            val accountRaw = cell(row, fields, MappedField.ACCOUNT)
            val rawDate = cell(row, fields, MappedField.DATE)
            val classified = classifyMappedDate(rawDate)
            val tradeDate = dateForOrder(classified, evaluation.dateResolution.order)
            if (classified.kind == DateCellKind.NUMERIC && tradeDate == null &&
                evaluation.dateResolution.order == null
            ) {
                rowWarnings += "Date ${quoted(rawDate.orEmpty())} can be read " +
                    "day/month or month/day; date order not chosen - " +
                    "verify in review"
            }
            // A future-dated row keeps its date: finishRow leaves it
            // unclassified for review (mapped.py:1295 refuses the
            // row). Nulling the date here hid which date was wrong.
            transactions += finishRow(
                ParsedTransaction(
                    source = SourceKind.COLUMN_MAPPING,
                    sourceRow = row.lineNumber,
                    externalId = cell(row, fields, MappedField.TRANSACTION_ID),
                    instrument = InstrumentRef(
                        isin = isin,
                        symbol = ticker,
                        name = name,
                        folioMasked = if (isMf) maskAccountRef(accountRaw) else null,
                    ),
                    type = if (refusal != null) null else type,
                    rawType = cell(row, fields, MappedField.TYPE),
                    tradeDate = tradeDate,
                    quantity = quantity,
                    price = price,
                    amount = amount,
                    charges = charges,
                    currency = "INR",
                    accountMasked = maskAccountRef(accountRaw)
                        ?: data.preambleAccountMasked,
                    panMasked = data.preamblePanMasked,
                    warnings = rowWarnings,
                    rawFields = rawFieldMap(data.headers, row) + buildMap {
                        put("kind", kindName(kind, isMf))
                        if (effective.accountName.isNotEmpty()) {
                            put("institution", effective.accountName)
                        }
                        effective.sheet?.let { put("sheet", it) }
                        effective.sourceFileKind?.let { put("file_kind", it) }
                    },
                ),
            )
        }
        warnings += "Columns matched as: " + data.headers.indices
            .filter { fields[it] != MappedField.IGNORE }
            .joinToString { "${data.headers[it]}=${fields[it].name.lowercase()}" } +
            " - verify in review"
        return ParseResult(
            source = SourceKind.COLUMN_MAPPING,
            transactions = transactions,
            panMasked = data.preamblePanMasked,
            warnings = warnings,
            skippedRows = evaluation.leftOut.values.sum() + extraSkipped,
        )
    }

    /** ISO 6166 check digit (Luhn over letters as 10-35), as in core:feeds. */
    private fun isinCheckDigitOk(code: String): Boolean {
        val digits = buildString {
            for (ch in code) append(Character.digit(ch, 36).toString())
        }
        var total = 0
        for ((pos, ch) in digits.reversed().withIndex()) {
            val n = (ch - '0') * if (pos % 2 == 0) 1 else 2
            total += n / 10 + n % 10
        }
        return total % 10 == 0
    }

    private fun kindName(kind: MappedInstrumentKind?, isMf: Boolean): String =
        when (kind) {
            MappedInstrumentKind.MUTUAL_FUND -> "mutual_fund"
            MappedInstrumentKind.ETF -> "etf"
            MappedInstrumentKind.SGB -> "sgb"
            MappedInstrumentKind.EQUITY -> "equity"
            else -> if (isMf) "mutual_fund" else "equity"
        }

    // ------------------------------------------------------------------
    // Saved mappings (`mapped_columns.py:815-1054`, mapped.py:1870-2090)
    // ------------------------------------------------------------------

    /** Saved-mapping identity: file kind + normalised headings. */
    fun signature(fileKind: String, columns: List<String>): String {
        val normalized = columns.map {
            it.trim().replace(Regex("""\s+"""), " ").lowercase()
        }
        val payload = fileKind + "\n" + normalized.joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Merge a saved or supplied mapping over the default
     * (`_merge_mapping`). Saved fields apply only when they cover
     * every column; a supplied mapping replaces the answers whole
     * (typed mappings cannot express "key absent" as Chavanni's
     * dict can). The saved date order is marked so a contradiction
     * with this file re-asks instead of silently applying.
     */
    fun mergeMapping(
        data: TabularData,
        saved: ColumnMapping?,
        supplied: ColumnMapping?,
        fromSaved: Boolean = false,
    ): ColumnMapping {
        var base = defaultMapping(data)
        if (saved != null) {
            base = base.copy(
                fields = if (saved.fields.size == data.headers.size) {
                    saved.fields
                } else {
                    base.fields
                },
                fileKind = saved.fileKind,
                typeSource = saved.typeSource,
                wordMeanings = saved.wordMeanings,
                statusMeanings = saved.statusMeanings,
                dateOrder = saved.dateOrder,
                amountBasis = saved.amountBasis,
                chargesAreCredits = saved.chargesAreCredits,
                chargesTotalChoice = saved.chargesTotalChoice,
                columns = data.headers,
                sourceFileKind = saved.sourceFileKind ?: base.sourceFileKind,
                sheet = saved.sheet,
                accountName = saved.accountName,
                instruments = saved.instruments,
                usedSavedMapping = fromSaved,
                dateOrderFromSaved = saved.dateOrder != null && fromSaved,
            )
        }
        if (supplied != null) {
            base = supplied.copy(
                columns = if (supplied.columns.isEmpty()) {
                    data.headers
                } else {
                    supplied.columns
                },
                usedSavedMapping = false,
                dateOrderFromSaved = false,
            )
        }
        return base
    }

    /** Newest committed saved mapping fitting these columns, if any. */
    fun findSavedMapping(
        saved: List<SavedColumnMapping>,
        fileKind: String,
        columns: List<String>,
    ): SavedColumnMapping? {
        val signature = signature(fileKind, columns)
        return saved.filter { it.committed && it.signature == signature }
            .maxByOrNull { it.id }
    }

    /** Committed saved mappings, newest first, one per signature. */
    fun listSavedMappings(
        saved: List<SavedColumnMapping>,
    ): List<SavedColumnMapping> {
        val seen = mutableSetOf<String>()
        return saved.filter { it.committed }
            .sortedByDescending { it.id }
            .filter { seen.add(it.signature) }
    }

    /**
     * Build the record to persist for a mapping (`save_mapping`):
     * transient flags are stripped, the signature is computed from
     * the headings, and the record is not committed until the
     * import it belongs to commits.
     */
    fun saveMapping(
        existing: List<SavedColumnMapping>,
        importFileId: Long?,
        mapping: ColumnMapping,
        createdAt: String,
        committed: Boolean = false,
    ): SavedColumnMapping {
        val columns = mapping.columns
        val fileKind = mapping.sourceFileKind ?: "csv"
        val payload = mapping.copy(
            columns = columns,
            sourceFileKind = fileKind,
            usedSavedMapping = false,
            dateOrderFromSaved = false,
        )
        return SavedColumnMapping(
            id = (existing.maxOfOrNull { it.id } ?: 0L) + 1L,
            importFileId = importFileId,
            fileKind = fileKind,
            columns = columns,
            signature = signature(fileKind, columns),
            mapping = payload,
            createdAt = createdAt,
            committed = committed,
        )
    }

    /**
     * Delete a saved mapping and every older one with the same
     * signature (`delete_saved_mapping`). Returns the remaining
     * records and how many were deleted.
     */
    fun deleteSavedMapping(
        saved: List<SavedColumnMapping>,
        mappingId: Long,
    ): Pair<List<SavedColumnMapping>, Int> {
        val target = saved.firstOrNull { it.id == mappingId }
            ?: return saved to 0
        val remaining = saved.filter { it.signature != target.signature }
        return remaining to (saved.size - remaining.size)
    }

    /**
     * Analyze with the saved mapping for these columns when the
     * user has not supplied one (`analyze_mapping`): the saved
     * answers are applied, marked as saved, and any contradiction
     * with this file becomes a question again.
     */
    fun analyzeWithSaved(
        data: TabularData,
        saved: List<SavedColumnMapping>,
        sourceFileKind: String,
        supplied: ColumnMapping? = null,
        knownInstrumentKeys: Set<String> = emptySet(),
    ): MappingAnalysis {
        val savedRow = findSavedMapping(saved, sourceFileKind, data.headers)
        val fromSaved = supplied == null && savedRow != null
        val effective = mergeMapping(
            data,
            saved = if (supplied == null) savedRow?.mapping else null,
            supplied = supplied,
            fromSaved = fromSaved,
        ).copy(sourceFileKind = sourceFileKind)
        val analysis = analyze(
            data, effective,
            fromSaved = fromSaved,
            savedFit = savedRow != null,
            knownInstrumentKeys = knownInstrumentKeys,
        )
        return analysis.copy(savedMappingId = savedRow?.id)
    }

    /**
     * Parse with the saved mapping fitting these columns, or null
     * when none fits (`parse_with_saved_mapping`). Questions the
     * saved mapping no longer answers stay needs-review rows with
     * warnings, per the preview adaptation.
     */
    fun parseWithSavedMapping(
        data: TabularData,
        saved: List<SavedColumnMapping>,
        sourceFileKind: String,
    ): ParseResult? {
        val savedRow = findSavedMapping(saved, sourceFileKind, data.headers)
            ?: return null
        val effective = mergeMapping(
            data, saved = savedRow.mapping, supplied = null, fromSaved = true,
        ).copy(sourceFileKind = sourceFileKind)
        return parseInternal(data, effective, fromSaved = true, savedFit = true)
    }

    // ------------------------------------------------------------------
    // Persistence encoding
    // ------------------------------------------------------------------

    private fun percentEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val ch = byte.toInt().toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '.' || ch == '_' || ch == '-'
            ) {
                out.append(ch)
            } else {
                out.append('%').append("%02X".format(byte.toInt() and 0xFF))
            }
        }
        return out.toString()
    }

    private fun percentDecode(value: String): String? {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < value.length) {
            if (value[i] == '%') {
                if (i + 2 >= value.length) return null
                val hex = value.substring(i + 1, i + 3)
                if (hex.any { it !in "0123456789abcdefABCDEF" }) return null
                bytes += hex.toInt(16).toByte()
                i += 3
            } else {
                // Plain (pre-escaping) values decode as themselves.
                value[i].toString().toByteArray(Charsets.UTF_8)
                    .forEach { bytes += it }
                i++
            }
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    /**
     * Compact saved-mapping encoding. Every free-text component is
     * percent-escaped, so account names, sheet names, headings and
     * instrument labels containing separators round-trip exactly.
     * Transient flags (used-saved, date-order-from-saved) are not
     * persisted, as in Chavanni's save payload.
     */
    fun encode(mapping: ColumnMapping): String {
        val parts = mutableListOf(
            "v=2",
            "fields=" + mapping.fields.joinToString(",") { it.name },
        )
        if (mapping.columns.isNotEmpty()) {
            parts += "columns=" + mapping.columns.joinToString(",") {
                percentEncode(it)
            }
        }
        mapping.sourceFileKind?.let { parts += "sourceKind=${percentEncode(it)}" }
        mapping.sheet?.let { parts += "sheet=${percentEncode(it)}" }
        if (mapping.accountName.isNotEmpty()) {
            parts += "account=${percentEncode(mapping.accountName)}"
        }
        mapping.fileKind?.let { parts += "kind=${it.name}" }
        mapping.typeSource?.let { parts += "typeSource=${it.name}" }
        mapping.dateOrder?.let { parts += "dateOrder=${it.name}" }
        mapping.amountBasis?.let { parts += "amountBasis=${it.name}" }
        if (mapping.chargesAreCredits) parts += "chargesAreCredits=1"
        mapping.chargesTotalChoice?.let { parts += "chargesTotal=${it.name}" }
        if (mapping.wordMeanings.isNotEmpty()) {
            parts += "words=" + mapping.wordMeanings.entries
                .joinToString(",") { "${percentEncode(it.key)}:${it.value.name}" }
        }
        // Only status columns that exist in this mapping encode;
        // decode drops out-of-range indexes, so emitting one would
        // make encode/decode lossy for an impossible mapping.
        val encodableStatus = mapping.statusMeanings.filterKeys {
            it in mapping.fields.indices
        }
        if (encodableStatus.isNotEmpty()) {
            parts += "status=" + encodableStatus.entries
                .flatMap { (idx, words) ->
                    words.entries.map {
                        "$idx.${percentEncode(it.key)}:${it.value.name}"
                    }
                }.joinToString(",")
        }
        if (mapping.instruments.isNotEmpty()) {
            parts += "instruments=" + mapping.instruments.entries
                .joinToString(",") { (key, answer) ->
                    listOf(
                        percentEncode(key),
                        percentEncode(answer.isin.orEmpty()),
                        percentEncode(answer.ticker.orEmpty()),
                        percentEncode(answer.name.orEmpty()),
                        percentEncode(answer.kind.orEmpty()),
                        if (answer.existing) "1" else "0",
                    ).joinToString("~")
                }
        }
        return parts.joinToString(";")
    }

    /**
     * Tolerant decode: unknown parts are ignored, never guessed; a
     * mapping that does not cover [columnCount] columns is refused.
     */
    fun decode(encoded: String, columnCount: Int): ColumnMapping? {
        val map = encoded.split(";").mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq) to part.substring(eq + 1)
        }.toMap()
        val fields = map["fields"]?.split(",")?.map { name ->
            runCatching { MappedField.valueOf(name) }.getOrNull()
                ?: return null
        } ?: return null
        if (fields.size != columnCount) return null
        val columns = map["columns"]?.split(",")?.map { percentDecode(it) ?: return null }
            ?: emptyList()
        if (columns.isNotEmpty() && columns.size != columnCount) return null
        fun <T : Enum<T>> enumOrNull(value: String?, values: List<T>): T? =
            values.firstOrNull { it.name == value }
        val words = map["words"]?.split(",")?.mapNotNull { entry ->
            val colon = entry.lastIndexOf(':')
            if (colon <= 0) return@mapNotNull null
            val meaning = enumOrNull(
                entry.substring(colon + 1), WordMeaning.entries,
            ) ?: return@mapNotNull null
            val key = percentDecode(entry.substring(0, colon))
                ?: return@mapNotNull null
            if (key.isEmpty()) null else key to meaning
        }?.toMap() ?: emptyMap()
        val status = mutableMapOf<Int, MutableMap<String, StatusMeaning>>()
        map["status"]?.split(",")?.forEach { entry ->
            val colon = entry.lastIndexOf(':')
            val dot = entry.indexOf('.')
            if (colon <= 0 || dot <= 0) return@forEach
            val idx = entry.substring(0, dot).toIntOrNull() ?: return@forEach
            if (idx !in 0 until columnCount) return@forEach
            val meaning = enumOrNull(
                entry.substring(colon + 1), StatusMeaning.entries,
            ) ?: return@forEach
            val key = percentDecode(entry.substring(dot + 1, colon))
                ?: return@forEach
            if (key.isEmpty()) return@forEach
            status.getOrPut(idx) { mutableMapOf() }[key] = meaning
        }
        val instruments = mutableMapOf<String, InstrumentAnswer>()
        map["instruments"]?.split(",")?.forEach { entry ->
            val pieces = entry.split("~")
            if (pieces.size != 6) return@forEach
            val decoded = pieces.map { percentDecode(it) ?: return@forEach }
            if (decoded[0].isEmpty()) return@forEach
            instruments[decoded[0]] = InstrumentAnswer(
                isin = decoded[1].ifEmpty { null },
                ticker = decoded[2].ifEmpty { null },
                name = decoded[3].ifEmpty { null },
                kind = decoded[4].ifEmpty { null },
                existing = decoded[5] == "1",
            )
        }
        return ColumnMapping(
            fields = fields,
            fileKind = enumOrNull(map["kind"], MappedFileKind.entries),
            typeSource = enumOrNull(map["typeSource"], TypeSource.entries),
            wordMeanings = words,
            statusMeanings = status,
            dateOrder = enumOrNull(map["dateOrder"], DateOrder.entries),
            amountBasis = enumOrNull(
                map["amountBasis"], AmountBasis.entries,
            ),
            chargesAreCredits = map["chargesAreCredits"] == "1",
            chargesTotalChoice = enumOrNull(
                map["chargesTotal"], ChargesTotalChoice.entries,
            ),
            columns = columns,
            sourceFileKind = map["sourceKind"]?.let { percentDecode(it) },
            sheet = map["sheet"]?.let { percentDecode(it) },
            accountName = map["account"]?.let { percentDecode(it) }.orEmpty(),
            instruments = instruments,
        )
    }
}
