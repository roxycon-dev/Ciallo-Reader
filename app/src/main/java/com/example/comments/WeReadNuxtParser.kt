package com.example.comments

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin parser for Nuxt 2 SSR payloads (`window.__NUXT__=(function(a,b,...){return ...}(v1,v2,...))`).
 * Evaluates only static literal structures and parameter substitutions without executing JavaScript.
 */
internal object WeReadNuxtParser {
    private val nuxtScript = Regex("""window\.__NUXT__\s*=\s*""")
    private val iifeStart = Regex("""^\(\s*function\s*\(""")
    private val returnStart = Regex("""^return\s*(?=\{)""")

    fun parseState(html: String): JSONObject? {
        val match = nuxtScript.find(html) ?: return null
        val start = match.range.last + 1
        val endScript = html.indexOf("</script>", start, ignoreCase = true)
        val raw = (if (endScript > start) html.substring(start, endScript) else html.substring(start))
            .trim().removeSuffix(";")
        if (raw.isEmpty()) return null
        if (raw.startsWith("{")) {
            return runCatching { Parser(raw, emptyMap()).parseRoot() as? JSONObject }.getOrNull()
        }
        return runCatching { parseIife(raw) }.getOrNull()
    }

    private fun parseIife(raw: String): JSONObject? {
        val paramStart = (iifeStart.find(raw) ?: return null).range.last + 1
        val paramEnd = raw.indexOf(')', paramStart)
        if (paramEnd < 0) return null
        val params = raw.substring(paramStart, paramEnd)
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }

        val bodyOpen = raw.indexOf('{', paramEnd)
        if (bodyOpen < 0) return null
        if (raw.substring(paramEnd + 1, bodyOpen).isNotBlank()) return null
        val bodyClose = findMatchingBrace(raw, bodyOpen) ?: return null
        val body = raw.substring(bodyOpen + 1, bodyClose).trim()
        val returnEnd = (returnStart.find(body) ?: return null).range.last + 1
        val returnExpr = body.substring(returnEnd).trim().removeSuffix(";")

        val callOpen = raw.indexOf('(', bodyClose + 1)
        if (callOpen < 0) return null
        val callClose = findMatchingParen(raw, callOpen) ?: return null
        val beforeCall = raw.substring(bodyClose + 1, callOpen).trim()
        val afterCall = raw.substring(callClose + 1).trim()
        if (!((beforeCall.isEmpty() && afterCall == ")") || (beforeCall == ")" && afterCall.isEmpty()))) return null
        val argsRaw = raw.substring(callOpen + 1, callClose)
        val args = Parser(argsRaw, emptyMap()).parseArgumentList()
        if (params.size != args.size) return null
        val env = HashMap<String, Any?>(params.size * 2)
        for (i in params.indices) {
            env[params[i]] = args.getOrNull(i)
        }
        return Parser(returnExpr, env).parseRoot() as? JSONObject
    }

    private fun findMatchingBrace(text: String, openIndex: Int): Int? = findMatching(text, openIndex, '{', '}')
    private fun findMatchingParen(text: String, openIndex: Int): Int? = findMatching(text, openIndex, '(', ')')

    private fun findMatching(text: String, openIndex: Int, openCh: Char, closeCh: Char): Int? {
        var depth = 0
        var inString = false
        var quote = '"'
        var escaped = false
        var i = openIndex
        while (i < text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) inString = false
            } else {
                when (ch) {
                    '"', '\'' -> { inString = true; quote = ch }
                    openCh -> depth++
                    closeCh -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return null
    }

    private class Parser(
        private val src: String,
        private val env: Map<String, Any?>,
    ) {
        private var pos = 0

        fun parseRoot(): Any? = parseValue().also { require(atEnd()) }

        private fun atEnd(): Boolean {
            skipWhitespace()
            return pos == src.length
        }

        fun parseArgumentList(): List<Any?> {
            val result = ArrayList<Any?>()
            skipWhitespace()
            while (pos < src.length) {
                result.add(parseValue())
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    skipWhitespace()
                } else break
            }
            require(atEnd())
            return result
        }

        private fun parseValue(depth: Int = 0): Any? {
            require(depth <= 100)
            skipWhitespace()
            require(pos < src.length)
            return when (src[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"', '\'' -> parseString()
                '-', '+', '.', in '0'..'9' -> parseNumber()
                '!' -> parseMinifiedBoolean()
                else -> parseKeywordOrIdentifier(depth)
            }
        }

        private fun parseObject(depth: Int): JSONObject {
            val obj = JSONObject()
            pos++ // '{'
            skipWhitespace()
            while (pos < src.length && src[pos] != '}') {
                val key = when (src[pos]) {
                    '"', '\'' -> parseString()
                    else -> parseKeyToken()
                }
                skipWhitespace()
                consume(':')
                val value = parseValue(depth + 1)
                if (value != null) obj.put(key, value)
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    skipWhitespace()
                } else break
            }
            consume('}')
            return obj
        }

        private fun parseArray(depth: Int): JSONArray {
            val arr = JSONArray()
            pos++ // '['
            skipWhitespace()
            while (pos < src.length && src[pos] != ']') {
                val value = parseValue(depth + 1)
                arr.put(value ?: JSONObject.NULL)
                skipWhitespace()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                    skipWhitespace()
                } else break
            }
            consume(']')
            return arr
        }

        private fun parseString(): String {
            val quote = src[pos++]
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == quote) return sb.toString()
                if (ch == '\\' && pos < src.length) {
                    when (val esc = src[pos++]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        '\\', '"', '\'', '/' -> sb.append(esc)
                        'u' -> {
                            sb.append(readHexChar(4))
                        }
                        'x' -> {
                            sb.append(readHexChar(2))
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun readHexChar(length: Int): Char {
            val code = src.substring(pos, pos + length).toInt(16)
            pos += length
            return code.toChar()
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-' || src[pos] == '+') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] in ".eE+-")) {
                if ((src[pos] == '+' || src[pos] == '-') && src[pos - 1] !in "eE") break
                pos++
            }
            val token = src.substring(start, pos)
            return token.toLongOrNull() ?: token.toDouble()
        }

        private fun parseMinifiedBoolean(): Boolean {
            pos++ // '!'
            skipWhitespace()
            val digit = src.getOrNull(pos)
            require(digit == '0' || digit == '1')
            pos++
            return digit == '0'
        }

        private fun parseKeyToken(): String {
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_' || src[pos] == '$')) pos++
            require(pos > start)
            return src.substring(start, pos)
        }

        private fun parseKeywordOrIdentifier(depth: Int): Any? {
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_' || src[pos] == '$')) pos++
            val token = src.substring(start, pos)
            return when (token) {
                "true" -> true
                "false" -> false
                "null", "undefined", "NaN", "Infinity" -> null
                "void" -> {
                    skipWhitespace()
                    parseValue(depth + 1)
                    null
                }
                "new" -> {
                    // Handle `new Date(...)` or similar constructor literals safely by skipping arguments.
                    skipWhitespace()
                    while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_' || src[pos] == '.')) pos++
                    skipWhitespace()
                    if (pos < src.length && src[pos] == '(') {
                        val close = findMatchingParen(src, pos)
                        pos = requireNotNull(close) + 1
                    }
                    null
                }
                else -> env.getValue(token)
            }
        }

        private fun consume(expected: Char) {
            require(pos < src.length && src[pos] == expected)
            pos++
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}
