package com.example.data

import kotlinx.coroutines.ensureActive
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PushbackInputStream
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

/** Only emit OpenDocument body paragraphs; styles, scripts, pictures and metadata are not prose. */
internal suspend fun readOpenDocument(source: File, target: File, zipped: Boolean) {
    val job = coroutineContext
    val xml = if (zipped) File.createTempFile("odt-", ".xml", target.parentFile) else source
    try {
        if (zipped) openBookZip(source).use { zip ->
            val body = zip.getEntry("content.xml") ?: error("ODT 缺少 content.xml")
            zip.getInputStream(body).use { input ->
                xml.outputStream().use { out ->
                    ArchiveBudget().copyEntry(input, out, body) {
                        job.ensureActive()
                        require(xml.usableSpace > IMPORT_RESERVE + 65536) { "存储空间不足" }
                    }
                }
            }
        }
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        xml.inputStream().buffered().use { input ->
            parser.setInput(input, null)
            var body = 0
            var paragraph = 0
            var written = 0L
            target.bufferedWriter().use { out ->
                fun append(value: String) {
                    written += value.length
                    require(written <= (64L shl 20)) { "OpenDocument 正文过大" }
                    out.write(value)
                }
                while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                    job.ensureActive()
                    when (parser.eventType) {
                        XmlPullParser.START_TAG -> when {
                            parser.name == "body" && body == 0 -> body = parser.depth
                            body > 0 && paragraph == 0 && (parser.name == "p" || parser.name == "h") ->
                                paragraph = parser.depth
                            paragraph > 0 -> when (parser.name) {
                                "tab" -> append("\t")
                                "line-break" -> append("\n")
                                "s" -> {
                                    val count = (0 until parser.attributeCount).firstOrNull { parser.getAttributeName(it) == "c" }
                                        ?.let { parser.getAttributeValue(it).toIntOrNull() } ?: 1
                                    append(" ".repeat(count.coerceIn(1, 1024)))
                                }
                            }
                        }
                        XmlPullParser.TEXT -> if (paragraph != 0) append(parser.text)
                        XmlPullParser.END_TAG -> {
                            if (paragraph == parser.depth) {
                                append("\n")
                                paragraph = 0
                            }
                            if (body == parser.depth) body = 0
                        }
                    }
                    parser.next()
                }
            }
        }
    } finally {
        if (zipped) xml.delete()
    }
}

private data class RtfState(var skip: Boolean = false, var fallback: Int = 1, var charset: Charset = charset("windows-1252"))
private val rtfHidden = setOf(
    "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "filetbl", "listtable",
    "listoverridetable", "generator", "fldinst", "xmlnstbl", "datastore", "themedata",
    "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf",
)
private val rtfSymbols = mapOf(
    "par" to "\n", "line" to "\n", "page" to "\n", "row" to "\n", "tab" to "\t", "cell" to "\t",
    "emdash" to "—", "endash" to "–", "bullet" to "•", "lquote" to "‘", "rquote" to "’",
    "ldblquote" to "“", "rdblquote" to "”",
)

/** Decode literal and hex bytes together so a two-byte GBK/Big5 character is never split into two escapes. */
internal suspend fun readRtf(source: File, target: File) {
    val job = coroutineContext
    val stack = ArrayDeque<RtfState>()
    var state = RtfState()
    var skipChars = 0
    var valid = false
    val bytes = ByteArrayOutputStream()
    PushbackInputStream(source.inputStream().buffered()).use { input ->
        target.bufferedWriter().use { out ->
            fun flush() {
                if (bytes.size() == 0) return
                out.write(bytes.toByteArray().toString(state.charset))
                bytes.reset()
            }
            fun literal(b: Int) {
                if (skipChars > 0) skipChars--
                else if (!state.skip) {
                    bytes.write(b)
                    if (bytes.size() >= 8192 && b < 128) flush()
                    require(bytes.size() <= (4 shl 20)) { "RTF 文本段过长" }
                }
            }
            var steps = 0
            while (true) {
                if (++steps % 8192 == 0) {
                    job.ensureActive()
                    require(target.usableSpace >= IMPORT_RESERVE + 65536) { "存储空间不足" }
                }
                val b = input.read()
                if (b < 0) break
                when (b.toChar()) {
                    '{' -> {
                        flush()
                        require(stack.size < 512) { "RTF 结构过深" }
                        stack.addLast(state)
                        state = state.copy()
                        skipChars = 0
                    }
                    '}' -> {
                        flush()
                        state = stack.removeLastOrNull() ?: error("RTF 分组损坏")
                        skipChars = 0
                        if (stack.isEmpty()) break
                    }
                    '\r', '\n' -> Unit
                    '\\' -> {
                        var c = input.read()
                        require(c >= 0) { "RTF 文件不完整" }
                        when (c.toChar()) {
                            '\\', '{', '}' -> literal(c)
                            '~' -> literal(32)
                            '\'' -> {
                                val high = Character.digit(input.read(), 16)
                                val low = Character.digit(input.read(), 16)
                                require(high >= 0 && low >= 0) { "RTF 转义字符损坏" }
                                literal(high * 16 + low)
                            }
                            '*' -> { flush(); state.skip = true }
                            in 'A'..'Z', in 'a'..'z' -> {
                                val word = StringBuilder()
                                while (c in 65..90 || c in 97..122) {
                                    require(word.length < 64)
                                    word.append(c.toChar())
                                    c = input.read()
                                }
                                val negative = c == 45
                                if (negative) c = input.read()
                                var number = 0L
                                while (c in 48..57) {
                                    number = number * 10 + c - 48
                                    require(number <= 0xffffffffL)
                                    c = input.read()
                                }
                                if (c >= 0 && c != 32) input.unread(c)
                                val n = (if (negative) -number else number).toInt()
                                flush()
                                when (val key = word.toString()) {
                                    "rtf" -> valid = true
                                    in rtfHidden -> state.skip = true
                                    "bin" -> {
                                        require(n >= 0)
                                        var left = n.toLong()
                                        while (left > 0) {
                                            job.ensureActive()
                                            val skipped = input.skip(left)
                                            require(skipped > 0) { "RTF 附件不完整" }
                                            left -= skipped
                                        }
                                    }
                                    "ansicpg" -> state.charset = when (n) {
                                        936 -> charset("GB18030")
                                        950 -> charset("Big5")
                                        932 -> charset("Shift_JIS")
                                        949 -> charset("EUC-KR")
                                        65001 -> Charsets.UTF_8
                                        else -> runCatching { charset("windows-$n") }.getOrDefault(state.charset)
                                    }
                                    "uc" -> state.fallback = n.coerceIn(0, 256)
                                    "u" -> if (!state.skip) {
                                        out.write(n and 0xffff)
                                        skipChars = state.fallback
                                    }
                                    else -> if (!state.skip) rtfSymbols[key]?.let { out.write(it) }
                                }
                            }
                        }
                    }
                    else -> literal(b)
                }
            }
            flush()
            require(valid && stack.isEmpty()) { "RTF 文件不完整或格式错误" }
        }
    }
}
