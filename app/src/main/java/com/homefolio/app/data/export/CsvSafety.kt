package com.homefolio.app.data.export

/**
 * Spreadsheet-safe CSV cells, ported from Chavanni's
 * `core/export_format.py:escape_csv_cell`. A cell a spreadsheet could
 * run as a formula (leading `=`, `+`, `-`, `@`, tab or carriage
 * return, optionally after spaces) is prefixed with one apostrophe;
 * a value that already starts with an apostrophe gets another, so
 * the escaping is losslessly reversible ([unescapeCell]) if an
 * importer ever reads these files back.
 *
 * Quoting for commas/quotes/newlines is applied after escaping, so
 * the apostrophe sits inside the quoted cell where spreadsheets
 * still honour it as "text, not formula".
 */
object CsvSafety {

    private val FORMULA_STARTS = charArrayOf('=', '+', '-', '@', '\t', '\r')

    fun escapeCell(value: String): String {
        val escaped = when {
            value.isEmpty() -> value
            value.startsWith("'") -> "'$value"
            value[0] in FORMULA_STARTS ||
                value.trimStart(' ').firstOrNull()?.let { it in charArrayOf('=', '+', '-', '@') } == true ->
                "'$value"
            else -> value
        }
        return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + escaped.replace("\"", "\"\"") + "\""
        } else {
            escaped
        }
    }

    /** Inverse of the apostrophe escaping in [escapeCell] (before CSV unquoting). */
    fun unescapeCell(value: String): String =
        if (value.startsWith("'")) value.drop(1) else value
}
