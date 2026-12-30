package com.homefolio.feeds

import java.math.BigDecimal

/**
 * Minimal hand-rolled JSON parser (objects, arrays, strings with escapes,
 * numbers, booleans, null). Numbers become [BigDecimal] straight from the
 * source text, so prices never pass through Double.
 *
 * Why not kotlinx-serialization? This module is pure-Kotlin/JVM and
 * dependency-light by design: two JSON payloads (mfapi, Yahoo) with known
 * shapes do not justify a serialization runtime + compiler plugin in an
 * offline-first app whose whole pitch is a small, auditable surface.
 * Trade-off: no streaming (payloads are bounded: one scheme history / one
 * symbol chart), and callers navigate Maps/Lists with the helpers below.
 * Revisit if a third, deeply-nested JSON source appears.
 */
object MiniJson {
    /**
     * [rejectDuplicateKeys] for hostile payloads (backup restore):
     * a repeated object key must refuse, never silently keep the
     * last value — two `events` arrays would otherwise restore
     * only the second. Feed payloads keep the lenient default.
     */
    fun parse(text: String, rejectDuplicateKeys: Boolean = false): Any? {
        val p = Parser(text, rejectDuplicateKeys)
        val value = p.value()
        p.ws()
        require(p.atEnd()) { "Trailing characters after JSON value at ${p.pos}" }
        return value
    }

    private const val MAX_DEPTH = 100
    private const val MAX_NUMBER_CHARS = 64

    private class Parser(
        private val s: String,
        private val rejectDuplicateKeys: Boolean = false,
    ) {
        var pos = 0
        fun atEnd() = pos >= s.length
        fun ws() { while (pos < s.length && s[pos] in " \t\r\n") pos++ }

        fun value(depth: Int = 0): Any? {
            // Bounded nesting: a hostile/corrupt payload must fail with
            // IllegalArgumentException, not StackOverflowError (an Error
            // the refresh layer's Exception handlers cannot catch).
            require(depth <= MAX_DEPTH) { "JSON nested deeper than $MAX_DEPTH" }
            ws()
            require(pos < s.length) { "Unexpected end of JSON" }
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    require(c == '-' || c.isDigit()) { "Unexpected '$c' at $pos" }
                    number()
                }
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, pos)) { "Bad literal at $pos" }
            pos += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            ws()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (true) {
                ws()
                val key = string()
                ws(); expect(':')
                require(!rejectDuplicateKeys || key !in map) {
                    "Duplicate JSON key"
                }
                map[key] = value(depth + 1)
                ws()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect('}')
                return map
            }
        }

        private fun arr(depth: Int): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            ws()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (true) {
                list.add(value(depth + 1))
                ws()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect(']')
                return list
            }
        }

        private fun string(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                when (val c = s[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(pos < s.length) { "Dangling escape" }
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(pos + 4 <= s.length) { "Bad \\u escape" }
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun number(): BigDecimal {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            if (pos < s.length && s[pos] == '.') {
                pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            val text = s.substring(start, pos)
            // Prices/timestamps are short; a giant exponent or digit run
            // is corrupt input and can make BigDecimal arithmetic explode.
            require(text.length <= MAX_NUMBER_CHARS) { "JSON number too long at $start" }
            val expIndex = text.indexOfFirst { it == 'e' || it == 'E' }
            val exp = if (expIndex >= 0) text.substring(expIndex + 1) else ""
            require(exp.isEmpty() || (exp.toIntOrNull()?.let { kotlin.math.abs(it) <= 100 } == true)) {
                "JSON number exponent out of range at $start"
            }
            return BigDecimal(text)
        }

        private fun expect(c: Char) {
            require(pos < s.length && s[pos] == c) { "Expected '$c' at $pos" }
            pos++
        }
    }
}

// Typed navigation helpers; every failure is a loud IllegalArgumentException
// naming the field, so an upstream schema change fails visibly, not silently.

@Suppress("UNCHECKED_CAST")
fun Any?.asJsonObject(field: String): Map<String, Any?> =
    this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object at $field")

@Suppress("UNCHECKED_CAST")
fun Any?.asJsonArray(field: String): List<Any?> =
    this as? List<Any?> ?: throw IllegalArgumentException("Expected JSON array at $field")

fun Map<String, Any?>.reqString(field: String): String =
    this[field] as? String ?: throw IllegalArgumentException("Missing string field '$field'")

fun Map<String, Any?>.optString(field: String): String? = this[field] as? String

fun Map<String, Any?>.reqDecimal(field: String): BigDecimal = when (val v = this[field]) {
    is BigDecimal -> v
    is String -> BigDecimal(v)
    else -> throw IllegalArgumentException("Missing numeric field '$field'")
}
