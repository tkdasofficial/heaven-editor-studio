package com.heaven.editor.studio.android.io

import kotlin.math.abs

/**
 * Pure-Kotlin JSON parser and writer with zero Android org.json dependency so codecs
 * execute cleanly under both Android runtime and pure JVM unit tests.
 */
object PureJsonCodec {

    fun parseObject(json: String): Map<String, Any?> {
        val parsed = parse(json)
        @Suppress("UNCHECKED_CAST")
        return parsed as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected JSON object at root.")
    }

    fun parse(json: String): Any? {
        val stripped = if (json.startsWith("\uFEFF")) json.substring(1) else json
        val parser = Parser(stripped)
        val value = parser.readValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected trailing JSON content at index ${parser.pos}.")
        }
        return value
    }

    fun stringify(value: Any?, pretty: Boolean = false): String {
        val sb = StringBuilder(256)
        writeValue(value, sb, if (pretty) 0 else -1)
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.arr(key: String): List<Any?>? = this[key] as? List<Any?>

    fun Map<String, Any?>.str(key: String): String? = this[key] as? String

    fun Map<String, Any?>.num(key: String): Double? = (this[key] as? Number)?.toDouble()

    fun Map<String, Any?>.intVal(key: String, default: Int = 0): Int = (this[key] as? Number)?.toInt() ?: default

    fun Map<String, Any?>.boolVal(key: String, default: Boolean = false): Boolean = (this[key] as? Boolean) ?: default

    private class Parser(private val src: String) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                val c = src[pos]
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++ else break
            }
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON input.")
            return when (val ch = src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected character '$ch' at index $pos.")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val out = LinkedHashMap<String, Any?>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("Expected object key string at index $pos.")
                }
                val key = readString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after key '$key' at index $pos.")
                }
                pos++
                out[key] = readValue()
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated JSON object.")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' in JSON object at index $pos.")
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val out = ArrayList<Any?>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                out.add(readValue())
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated JSON array.")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' in JSON array at index $pos.")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated string escape.")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Invalid \\u escape.")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'.")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string.")
        }

        private fun readLiteral(expected: String, value: Any?): Any? {
            if (!src.startsWith(expected, pos)) {
                throw IllegalArgumentException("Invalid JSON literal at index $pos.")
            }
            pos += expected.length
            return value
        }

        private fun readNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length || src[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid JSON number at index $start.")
            }
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction in JSON number at index $pos.")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent in JSON number at index $pos.")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }
    }

    private fun writeValue(value: Any?, sb: StringBuilder, indent: Int) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long -> sb.append(value.toString())
            is Float -> {
                if (value.isNaN() || value.isInfinite()) sb.append("0") else {
                    val clean = if (abs(value - value.toLong()) < 1e-6f && abs(value) < 1e9f) value.toLong().toString() else value.toString()
                    sb.append(clean)
                }
            }
            is Double -> {
                if (value.isNaN() || value.isInfinite()) sb.append("0") else sb.append(value.toString())
            }
            is Number -> sb.append(value.toString())
            is String -> writeEscapedString(value, sb)
            is Map<*, *> -> {
                sb.append('{')
                val nextIndent = if (indent >= 0) indent + 2 else -1
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    if (nextIndent >= 0) {
                        sb.append('\n').append(" ".repeat(nextIndent))
                    }
                    writeEscapedString(k.toString(), sb)
                    sb.append(if (nextIndent >= 0) ": " else ":")
                    writeValue(v, sb, nextIndent)
                }
                if (!first && indent >= 0) {
                    sb.append('\n').append(" ".repeat(indent))
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(item, sb, indent)
                }
                sb.append(']')
            }
            is FloatArray -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    writeValue(value[i], sb, indent)
                }
                sb.append(']')
            }
            is IntArray -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    sb.append(value[i])
                }
                sb.append(']')
            }
            else -> writeEscapedString(value.toString(), sb)
        }
    }

    private fun writeEscapedString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code < 0x20) {
                        sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append('"')
    }
}
