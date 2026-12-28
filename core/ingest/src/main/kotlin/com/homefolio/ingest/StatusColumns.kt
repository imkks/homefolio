package com.homefolio.ingest

import java.text.Normalizer

/**
 * Order-status column detection, ported from Chavanni
 * `parsers/status_columns.py` (shared by the Zerodha and
 * column-mapping readers there).
 *
 * A status heading (Status / Order Status / Order State / Order
 * Result — not a bare State column) is a status column. Any other
 * unmapped column is one only when it holds a whole-cell closed
 * status word in a trade row; a closed word beside other text in
 * such a column is a damaged status cell to name, never to guess.
 * Use-only words and free remarks are never status.
 */

val STATUS_LEAVE_WORDS: Set<String> = setOf(
    "rejected", "cancelled", "canceled", "failed", "declined", "error",
    "expired", "notexecuted", "unfilled", "cancelledrejected",
)
val STATUS_USE_WORDS: Set<String> = setOf(
    "completed", "complete", "filled", "executed", "success",
    "successful", "processed", "traded", "accepted", "approved", "done",
)

private val MAX_STATUS_KEY_CHARS =
    (STATUS_LEAVE_WORDS + STATUS_USE_WORDS).maxOf { it.length }

private fun isWordChar(ch: Char): Boolean {
    val type = Character.getType(ch)
    return type == Character.UPPERCASE_LETTER.toInt() ||
        type == Character.LOWERCASE_LETTER.toInt() ||
        type == Character.TITLECASE_LETTER.toInt() ||
        type == Character.MODIFIER_LETTER.toInt() ||
        type == Character.OTHER_LETTER.toInt() ||
        type == Character.DECIMAL_DIGIT_NUMBER.toInt() ||
        type == Character.LETTER_NUMBER.toInt() ||
        type == Character.OTHER_NUMBER.toInt() ||
        type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()
}

/**
 * Python str.casefold() (status_columns.py:39,55), not just lowercase:
 * ß folds to ss and final sigma to sigma, so a heading/status written
 * either way keys identically.
 */
private fun caseFold(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        .replace("ß", "ss").replace("ς", "σ")

/** Split into words keeping letters, digits and marks of every script. */
fun unicodeWords(text: String?): List<String> {
    val folded = caseFold(text.orEmpty())
    val words = mutableListOf<String>()
    val current = StringBuilder()
    for (ch in folded) {
        if (isWordChar(ch)) {
            current.append(ch)
        } else if (current.isNotEmpty()) {
            words += current.toString()
            current.setLength(0)
        }
    }
    if (current.isNotEmpty()) words += current.toString()
    return words
}

/** Identity key ignoring case, spaces and punctuation, keeping marks. */
fun normKey(text: String?): String =
    caseFold(text.orEmpty()).filter(::isWordChar)

enum class StatusMeaning { USE, LEAVE_OUT }

/** Suggested meaning of one whole-cell status word, or null if unknown. */
fun statusWordSuggestion(word: String?): StatusMeaning? {
    val text = word.orEmpty()
    // NFKC can expand one character into many; do not normalise huge text.
    var count = 0
    for (ch in text) {
        if (isWordChar(ch)) {
            count++
            if (count > MAX_STATUS_KEY_CHARS) return null
        }
    }
    return when (normKey(text)) {
        in STATUS_LEAVE_WORDS -> StatusMeaning.LEAVE_OUT
        in STATUS_USE_WORDS -> StatusMeaning.USE
        else -> null
    }
}

fun statusWordKnown(word: String?): Boolean = statusWordSuggestion(word) != null

/** Status/Order Status (or Order State/Result), not a State column. */
fun looksLikeStatusHeading(name: String?): Boolean {
    val tokens = unicodeWords(name)
    val joined = tokens.joinToString("")
    if ("status" in tokens || joined in setOf("status", "orderstatus")) return true
    if ("order" in tokens && tokens.any { it == "state" || it == "result" }) return true
    return joined in setOf("orderstate", "orderresult")
}

/** True when a cell starts with a closed status word and continues. */
fun leaveWordNextToText(text: String?): Boolean {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return false
    if (statusWordSuggestion(raw) == StatusMeaning.LEAVE_OUT) return false
    val tokens = unicodeWords(raw)
    if (tokens.size < 2) return false
    var joined = ""
    for (idx in 0 until minOf(tokens.size, 4)) {
        joined += tokens[idx]
        if (joined in STATUS_LEAVE_WORDS && idx + 1 < tokens.size) return true
    }
    return false
}

data class StatusRow(
    val number: Int,
    val cells: List<String>,
    val trade: Boolean = true,
)

enum class StatusIssueKind { UNKNOWN, MIXED }

data class StatusIssue(
    val kind: StatusIssueKind,
    val columnIndex: Int,
    val columnLabel: String,
    val line: Int,
    val text: String,
)

data class StatusColumnsResult(
    val columns: List<Int>,
    val issues: List<StatusIssue>,
)

fun detectStatusColumns(
    headings: List<String>,
    rows: List<StatusRow>,
    knownColumns: Set<Int> = emptySet(),
): StatusColumnsResult {
    val tradeRows = rows.filter { it.trade }
    val width = maxOf(headings.size, tradeRows.maxOfOrNull { it.cells.size } ?: 0)
    val columns = mutableListOf<Int>()
    val issues = mutableListOf<StatusIssue>()
    for (index in 0 until width) {
        val heading = headings.getOrNull(index)?.trim().orEmpty()
        val label = heading.replace(Regex("""\s+"""), " ")
            .ifEmpty { "Column ${index + 1}" }
        val statusHeading = looksLikeStatusHeading(heading)
        if (index in knownColumns && !statusHeading) continue
        val values = tradeRows.mapNotNull { row ->
            row.cells.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { row to it }
        }
        if (values.isEmpty()) continue
        if (statusHeading) {
            columns += index
            for ((row, text) in values) {
                if (statusWordSuggestion(text) == null) {
                    issues += StatusIssue(
                        StatusIssueKind.UNKNOWN, index, label, row.number, text,
                    )
                }
            }
            continue
        }
        val judged = values.map { it.second }.toSet().associateWith { text ->
            statusWordSuggestion(text) to leaveWordNextToText(text)
        }
        val adjacent = values.filter { (_, text) ->
            val (suggestion, adj) = judged.getValue(text)
            suggestion == null && adj
        }
        val wholeLeave = values.any { (_, text) ->
            judged.getValue(text).first == StatusMeaning.LEAVE_OUT
        }
        if (adjacent.isNotEmpty()) {
            for ((row, text) in adjacent) {
                issues += StatusIssue(
                    StatusIssueKind.MIXED, index, label, row.number, text,
                )
            }
        } else if (wholeLeave) {
            columns += index
        }
    }
    return StatusColumnsResult(columns, issues)
}
