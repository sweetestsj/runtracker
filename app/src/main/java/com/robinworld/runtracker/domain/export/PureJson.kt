package com.robinworld.runtracker.domain.export

import java.util.Locale

internal sealed interface JsonValue {
    data object Null : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data class Num(val raw: String) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue
}

internal sealed interface JsonParseResult {
    data class Success(val value: JsonValue) : JsonParseResult
    data class Error(val reason: String) : JsonParseResult
}

internal object PureJson {
    private const val MAX_DEPTH = 64

    fun encode(value: JsonValue): String {
        val sb = StringBuilder(1024)
        appendValue(sb, value)
        return sb.toString()
    }

    fun numLong(value: Long): JsonValue = JsonValue.Num(value.toString())

    fun numInt(value: Int): JsonValue = JsonValue.Num(value.toString())

    fun numDouble(value: Double?): JsonValue {
        if (value == null || !value.isFinite()) return JsonValue.Null
        val normalized = if (value == 0.0) 0.0 else value
        return JsonValue.Num(normalized.toString())
    }

    fun numFloat(value: Float?): JsonValue {
        if (value == null || !value.isFinite()) return JsonValue.Null
        val normalized = if (value == 0.0f) 0.0f else value
        return JsonValue.Num(normalized.toString())
    }

    fun strOrNull(value: String?): JsonValue =
        if (value == null) JsonValue.Null else JsonValue.Str(value)

    private fun appendValue(sb: StringBuilder, value: JsonValue) {
        when (value) {
            JsonValue.Null -> sb.append("null")
            is JsonValue.Bool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.Num -> sb.append(value.raw)
            is JsonValue.Str -> appendQuotedString(sb, value.value)
            is JsonValue.Arr -> {
                sb.append('[')
                value.items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    appendValue(sb, item)
                }
                sb.append(']')
            }
            is JsonValue.Obj -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.fields) {
                    if (!first) sb.append(',')
                    first = false
                    appendQuotedString(sb, k)
                    sb.append(':')
                    appendValue(sb, v)
                }
                sb.append('}')
            }
        }
    }

    private fun appendQuotedString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    val code = ch.code
                    if (code < 0x20) {
                        sb.append("\\u")
                        sb.append(String.format(Locale.ROOT, "%04x", code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    fun parse(input: String): JsonParseResult {
        if (input.isBlank()) {
            return JsonParseResult.Error("JSON input is empty")
        }
        val parser = Parser(input)
        return try {
            val value = parser.parseRoot() ?: return JsonParseResult.Error(parser.errorReason)
            JsonParseResult.Success(value)
        } catch (_: Throwable) {
            JsonParseResult.Error("Malformed JSON input")
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0
        var errorReason: String = "Invalid JSON"
            private set

        fun parseRoot(): JsonValue? {
            skipWhitespace()
            val value = parseValue(0) ?: return null
            skipWhitespace()
            if (pos != src.length) {
                return fail("Unexpected trailing characters at position $pos")
            }
            return value
        }

        private fun parseValue(depth: Int): JsonValue? {
            if (depth > MAX_DEPTH) {
                return fail("JSON nesting depth exceeds $MAX_DEPTH")
            }
            skipWhitespace()
            if (pos >= src.length) {
                return fail("Unexpected end of JSON input")
            }
            return when (val ch = src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()?.let { JsonValue.Str(it) }
                't' -> parseLiteral("true", JsonValue.Bool(true))
                'f' -> parseLiteral("false", JsonValue.Bool(false))
                'n' -> parseLiteral("null", JsonValue.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> fail("Unexpected character '$ch' at position $pos")
            }
        }

        private fun parseObject(depth: Int): JsonValue? {
            pos++ // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, JsonValue>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return JsonValue.Obj(map)
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    return fail("Expected string key at position $pos")
                }
                val key = parseString() ?: return null
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    return fail("Expected ':' after key at position $pos")
                }
                pos++
                val value = parseValue(depth) ?: return null
                map[key] = value
                skipWhitespace()
                if (pos >= src.length) {
                    return fail("Unterminated object at position $pos")
                }
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonValue.Obj(map)
                    }
                    else -> return fail("Expected ',' or '}' at position $pos")
                }
            }
        }

        private fun parseArray(depth: Int): JsonValue? {
            pos++ // '['
            skipWhitespace()
            val list = ArrayList<JsonValue>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return JsonValue.Arr(list)
            }
            while (true) {
                val value = parseValue(depth) ?: return null
                list.add(value)
                skipWhitespace()
                if (pos >= src.length) {
                    return fail("Unterminated array at position $pos")
                }
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonValue.Arr(list)
                    }
                    else -> return fail("Expected ',' or ']' at position $pos")
                }
            }
        }

        private fun parseString(): String? {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) return fail("Unterminated escape sequence")
                        val esc = src[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) return fail("Invalid \\u escape at position $pos")
                                for (i in 0 until 4) {
                                    val hexCh = src[pos + i]
                                    val isHex = hexCh in '0'..'9' || hexCh in 'a'..'f' || hexCh in 'A'..'F'
                                    if (!isHex) {
                                        return fail("Invalid hex escape '\\u${src.substring(pos, pos + 4)}'")
                                    }
                                }
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toInt(16)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return fail("Invalid escape '\\$esc' at position ${pos - 1}")
                        }
                    }
                    ch.code < 0x20 -> return fail("Unescaped control character in string at position ${pos - 1}")
                    else -> sb.append(ch)
                }
            }
            return fail("Unterminated string literal")
        }

        private fun parseLiteral(expected: String, result: JsonValue): JsonValue? {
            if (pos + expected.length > src.length) {
                return fail("Unexpected end of input expecting '$expected'")
            }
            for (i in expected.indices) {
                if (src[pos + i] != expected[i]) {
                    return fail("Invalid literal at position $pos")
                }
            }
            pos += expected.length
            return result
        }

        private fun parseNumber(): JsonValue? {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length) return fail("Invalid number at position $start")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            } else {
                return fail("Invalid number at position $start")
            }

            if (pos < src.length && src[pos] == '.') {
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    return fail("Invalid fractional number at position $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }

            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    return fail("Invalid exponent in number at position $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }

            return JsonValue.Num(src.substring(start, pos))
        }

        private fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        private fun <T> fail(reason: String): T? {
            errorReason = reason
            return null
        }
    }
}
