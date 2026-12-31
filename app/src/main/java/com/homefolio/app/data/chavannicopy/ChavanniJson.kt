package com.homefolio.app.data.chavannicopy

import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID

/**
 * Minimal JSON reader/writer for Chavanni `detail` / `summary` /
 * `metadata` blobs and for the preserved-row tenant codec.
 *
 * Why not org.json: unit tests run against the Android stub jar
 * where org.json throws, and this package's planner must stay
 * pure-JVM testable. Numbers are kept as [BigDecimal] built from
 * the literal text — never Double — so a preserved decimal is the
 * exact decimal Chavanni stored.
 */
object ChavanniJson {

    /** Parse to Map<String,Any?> / List<Any?> / String / Boolean /
     *  BigDecimal / null. Returns null on any malformed input. */
    fun parse(text: String?): Any? {
        if (text.isNullOrBlank()) return null
        val parser = Parser(text)
        val value = parser.value() ?: return null
        parser.skipWs()
        return if (parser.atEnd()) value else null
    }

    /** Parse a JSON object; empty map for blank/malformed/non-object. */
    fun parseObject(text: String?): Map<String, Any?> {
        val value = parse(text)
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?> ?: emptyMap()
    }

    fun write(value: Any?): String {
        val out = StringBuilder()
        writeInto(out, value)
        return out.toString()
    }

    private fun writeInto(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(out, value)
            is Boolean -> out.append(value.toString())
            is BigDecimal -> out.append(value.toPlainString())
            is Number -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, k.toString())
                    out.append(':')
                    writeInto(out, v)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (item in value) {
                    if (!first) out.append(',')
                    first = false
                    writeInto(out, item)
                }
                out.append(']')
            }
            else -> writeString(out, value.toString())
        }
    }

    private fun writeString(out: StringBuilder, value: String) {
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> {
                    if (ch < ' ') {
                        out.append("\\u")
                        out.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        out.append('"')
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWs() {
            while (pos < text.length && text[pos] in " \t\r\n") pos++
        }

        fun value(): Any? {
            skipWs()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", NULL_SENTINEL)
                else -> number()
            }?.takeUnless { it === NULL_SENTINEL }
        }

        private fun literal(word: String, result: Any): Any? {
            if (!text.startsWith(word, pos)) return null
            pos += word.length
            return result
        }

        private fun obj(): Map<String, Any?>? {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = string() ?: return null
                skipWs()
                if (pos >= text.length || text[pos] != ':') return null
                pos++
                // Distinguish JSON null (stored) from parse failure:
                // value() returns null for both, so check the literal.
                skipWs()
                val isNullLiteral = text.startsWith("null", pos)
                val v = value()
                if (v == null && !isNullLiteral) return null
                map[key] = v
                skipWs()
                if (pos >= text.length) return null
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
        }

        private fun arr(): List<Any?>? {
            pos++ // [
            val list = mutableListOf<Any?>()
            skipWs()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                skipWs()
                val isNullLiteral = text.startsWith("null", pos)
                val v = value()
                if (v == null && !isNullLiteral) return null
                list += v
                skipWs()
                if (pos >= text.length) return null
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
        }

        private fun string(): String? {
            if (pos >= text.length || text[pos] != '"') return null
            pos++
            val out = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (pos >= text.length) return null
                        when (val esc = text[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) return null
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: return null
                                pos += 4
                                // Surrogate pair, when present.
                                if (code in 0xD800..0xDBFF &&
                                    text.startsWith("\\u", pos) &&
                                    pos + 6 <= text.length
                                ) {
                                    val low = text.substring(pos + 2, pos + 6)
                                        .toIntOrNull(16)
                                    if (low != null && low in 0xDC00..0xDFFF) {
                                        pos += 6
                                        out.append(code.toChar())
                                        out.append(low.toChar())
                                    } else {
                                        out.append(code.toChar())
                                    }
                                } else {
                                    out.append(code.toChar())
                                }
                            }
                            else -> return null
                        }
                    }
                    else -> out.append(ch)
                }
            }
            return null
        }

        private fun number(): BigDecimal? {
            val start = pos
            if (pos < text.length && text[pos] == '-') pos++
            var sawDigit = false
            while (pos < text.length && text[pos].isDigit()) {
                pos++
                sawDigit = true
            }
            if (pos < text.length && text[pos] == '.') {
                pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) {
                    pos++
                }
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (!sawDigit) return null
            return runCatching {
                BigDecimal(text.substring(start, pos))
            }.getOrNull()
        }

        private companion object {
            val NULL_SENTINEL = Any()
        }
    }
}

/** SHA-256 hex of a string — identity keys, never raw identifiers. */
internal fun chavanniSha256(text: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal fun chavanniSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

/**
 * Deterministic name-based UUID (SHA-256, version-5-shaped bits)
 * from a stable natural key. Re-copying the same Chavanni database
 * plans the same UUIDs, so Room INSERT OR IGNORE makes the second
 * copy a counted no-op instead of a duplicate ledger.
 */
internal fun chavanniDeterministicUuid(naturalKey: String): UUID {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("chavanni-copy:$naturalKey".toByteArray(Charsets.UTF_8))
    val bytes = digest.copyOf(16)
    bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x50).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
    var msb = 0L
    var lsb = 0L
    for (i in 0..7) msb = (msb shl 8) or (bytes[i].toLong() and 0xFF)
    for (i in 8..15) lsb = (lsb shl 8) or (bytes[i].toLong() and 0xFF)
    return UUID(msb, lsb)
}

/** Exact decimal from stored TEXT; null for blank/malformed. */
internal fun chavanniDecimal(text: String?): BigDecimal? {
    val trimmed = text?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return runCatching { BigDecimal(trimmed) }.getOrNull()
}
