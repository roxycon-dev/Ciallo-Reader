package com.example.source.sync

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.CancellationException

internal object SourceCatalogLimits {
    const val PAYLOAD = 256 * 1024
    const val STATE = 2 * PAYLOAD + 128
}

enum class SourceCatalogRejectReason {
    TOO_LARGE, MALFORMED, INCOMPATIBLE,
    INVALID_SOURCES, ROLLBACK, EQUIVOCATION, STORAGE, NETWORK, HTTP_STATUS
}

class SourceCatalogRejected(
    val reason: SourceCatalogRejectReason,
    val httpStatus: Int? = null,
    cause: Throwable? = null
) : IOException(if (httpStatus == null) reason.name else "HTTP $httpStatus", cause)

class VerifiedSourceCatalog<T> internal constructor(
    val revision: Int,
    val minEngine: Int,
    val maxEngine: Int,
    val payloadSha256Hex: String,
    val sources: T,
    internal val document: ByteArray
)

/** Validates the plain catalog from the fixed HTTPS publication channel, not executable code. */
class SourceCatalogVerifier<T>(
    private val engine: Int = 1,
    private val schema: Int = 1,
    private val channel: String = "stable",
    private val decodeWithApprovals: ((String, String) -> T)? = null,
    private val decodeSources: (String) -> T
) {
    init {
        require(engine > 0 && schema in 1..4)
        require(if (schema == 4) engine == 5 && channel == "stable" && decodeWithApprovals != null
                else if (schema == 3) engine in 3..4 && channel == "development" && decodeWithApprovals != null
                else channel == "stable" && decodeWithApprovals == null)
    }

    fun verify(document: ByteArray): VerifiedSourceCatalog<T> {
        if (document.size > SourceCatalogLimits.PAYLOAD) reject(SourceCatalogRejectReason.TOO_LARGE)
        val input = document.copyOf()
        val payloadJson = decodeUtf8(input)
        val inner = StrictCatalogJson(payloadJson).parseObject()
        val revision = inner["revision"]?.integerOrNull()
        val minEngine = inner["minEngine"]?.integerOrNull()
        val maxEngine = inner["maxEngine"]?.integerOrNull()
        val sources = inner["sources"]
        val approvals = inner["approvals"]
        val keys = setOf("schema", "channel", "revision", "minEngine", "maxEngine", "sources")
        val expectedKeys = if (schema >= 3) keys + "approvals" else keys
        if (inner.keys != expectedKeys || (schema >= 3 && approvals?.kind != JsonKind.ARRAY) ||
            inner["schema"]?.integerOrNull() != schema || inner["channel"]?.string != channel ||
            revision == null || minEngine == null || maxEngine == null || maxEngine < minEngine ||
            (schema == 3 && (minEngine != maxEngine || minEngine !in 3..4)) ||
            sources == null || sources.kind != JsonKind.ARRAY
        ) reject(SourceCatalogRejectReason.MALFORMED)
        if (engine !in minEngine..maxEngine) reject(SourceCatalogRejectReason.INCOMPATIBLE)
        val checked = try {
            val rows = payloadJson.substring(sources.start, sources.end)
            if (decodeWithApprovals != null && approvals != null)
                decodeWithApprovals.invoke(rows, payloadJson.substring(approvals.start, approvals.end))
            else decodeSources(rows)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reject(SourceCatalogRejectReason.INVALID_SOURCES)
        }
        return VerifiedSourceCatalog(
            revision, minEngine, maxEngine, sha256(input).hexLower(), checked, input
        )
    }
}

internal fun reject(reason: SourceCatalogRejectReason): Nothing = throw SourceCatalogRejected(reason)

internal fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

/** Exact entry bytes keep discovery cache keys stable across launches and across unrelated source updates. */
internal fun sourceEntryFingerprints(sources: String): List<String> = buildList {
    StrictCatalogJson(sources).parseObjectArray(128) { start, end ->
        add(sha256(sources.substring(start, end).toByteArray(Charsets.UTF_8)).hexLower())
    }
}

/** Validate an anonymous JSON list without retaining any upstream rows. */
internal fun requireStrictSourceObjectArray(source: String, maxEntries: Int) {
    StrictCatalogJson(source).parseObjectArray(maxEntries) { _, _ -> }
}

internal fun ByteArray.hexLower(): String = buildString(size * 2) {
    val hex = "0123456789abcdef"
    this@hexLower.forEach { b ->
        val unsigned = b.toInt() and 255
        append(hex[unsigned ushr 4])
        append(hex[unsigned and 15])
    }
}

internal fun decodeUtf8(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: java.nio.charset.CharacterCodingException) {
    reject(SourceCatalogRejectReason.MALFORMED)
}

/** Strict v5 sidecar: only a matching verified installed catalog may contribute its label. */
internal fun verifiedRuntimeDisplayVersion(bytes: ByteArray, revision: Int, digest: String): String? {
    if (bytes.size !in 1..SourceDisplayVersion.MAX_SIDECAR_BYTES) return null
    return try {
        val fields = StrictCatalogJson(decodeUtf8(bytes)).parseObject()
        if (fields.keys != setOf("schema", "revision", "displayVersion", "sha256") ||
            fields["schema"]?.string != "ciallo-source-version/v1" ||
            fields["revision"]?.integerOrNull() != revision ||
            !Regex("[0-9a-f]{64}").matches(digest) || fields["sha256"]?.string != digest
        ) null else SourceDisplayVersion.parse(fields["displayVersion"]?.string)
    } catch (_: SourceCatalogRejected) {
        null
    }
}

private enum class JsonKind { STRING, NUMBER, OBJECT, ARRAY, BOOLEAN, NULL }

private data class JsonSpan(
    val kind: JsonKind,
    val start: Int,
    val end: Int,
    val string: String? = null,
    val number: String? = null
) {
    fun integerOrNull(): Int? = number?.let { n ->
        if (n.isEmpty() || n.any { it !in '0'..'9' }) null else n.toIntOrNull()?.takeIf { it > 0 }
    }
}

/**
 * Narrow, strict RFC 8259 scanner: no duplicate keys (including escaped-equivalent keys),
 * no invalid UTF-16 escapes, full input consumption, depth/node limits. Only top-level
 * scalars and span references are retained; the nested source catalog is not materialized.
 */
private class StrictCatalogJson(private val input: String) {
    private var index = 0
    private var nodes = 0

    fun parseObject(): Map<String, JsonSpan> {
        skipWhite()
        val fields = linkedMapOf<String, JsonSpan>()
        objectToken(0, fields)
        skipWhite()
        if (index != input.length) malformed()
        return fields
    }

    fun parseObjectArray(maxEntries: Int, entrySpan: (Int, Int) -> Unit) {
        var count = 0
        skipWhite()
        need('[')
        skipWhite()
        if (!take(']')) {
            do {
                val entry = value(1)
                if (entry.kind != JsonKind.OBJECT || ++count > maxEntries) malformed()
                entrySpan(entry.start, entry.end)
                skipWhite()
            } while (take(','))
            need(']')
        }
        skipWhite()
        if (index != input.length) malformed()
    }

    private fun value(depth: Int): JsonSpan {
        if (depth > 24 || ++nodes > 30_000) malformed()
        skipWhite()
        val start = index
        return when (peek()) {
            '"' -> {
                val str = stringToken()
                JsonSpan(JsonKind.STRING, start, index, string = str)
            }
            '{' -> {
                objectToken(depth, null)
                JsonSpan(JsonKind.OBJECT, start, index)
            }
            '[' -> {
                arrayToken(depth)
                JsonSpan(JsonKind.ARRAY, start, index)
            }
            't' -> { literal("true"); JsonSpan(JsonKind.BOOLEAN, start, index) }
            'f' -> { literal("false"); JsonSpan(JsonKind.BOOLEAN, start, index) }
            'n' -> { literal("null"); JsonSpan(JsonKind.NULL, start, index) }
            '-', in '0'..'9' -> {
                numberToken()
                JsonSpan(JsonKind.NUMBER, start, index, number = input.substring(start, index))
            }
            else -> malformed()
        }
    }

    private fun objectToken(depth: Int, fields: MutableMap<String, JsonSpan>?) {
        need('{')
        skipWhite()
        if (take('}')) return
        val names = hashSetOf<String>()
        do {
            skipWhite()
            val key = stringToken()
            if (!names.add(key)) malformed()
            skipWhite()
            need(':')
            val v = value(depth + 1)
            fields?.put(key, v)
            skipWhite()
        } while (take(','))
        need('}')
    }

    private fun arrayToken(depth: Int) {
        need('[')
        skipWhite()
        if (take(']')) return
        do {
            value(depth + 1)
            skipWhite()
        } while (take(','))
        need(']')
    }

    private fun stringToken(): String {
        need('"')
        val out = StringBuilder()
        while (index < input.length) {
            val c = input[index++]
            if (c == '"') {
                var i = 0
                // Raw UTF-8 was decoded strictly; escaped unicode must also be scalar-valid.
                while (i < out.length) {
                    if (out[i].isHighSurrogate()) {
                        if (++i >= out.length || !out[i].isLowSurrogate()) malformed()
                    } else if (out[i].isLowSurrogate()) malformed()
                    i++
                }
                return out.toString()
            }
            if (c.code < 0x20) malformed()
            if (c != '\\') {
                out.append(c)
                continue
            }
            if (index >= input.length) malformed()
            when (val e = input[index++]) {
                '"', '\\', '/' -> out.append(e)
                'b' -> out.append('\b')
                'f' -> out.append('\u000c')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (input.length - index < 4) malformed()
                    var code = 0
                    repeat(4) {
                        val h = input[index++]
                        val digit = when (h) {
                            in '0'..'9' -> h - '0'
                            in 'a'..'f' -> h - 'a' + 10
                            in 'A'..'F' -> h - 'A' + 10
                            else -> malformed()
                        }
                        code = (code shl 4) or digit
                    }
                    out.append(code.toChar())
                }
                else -> malformed()
            }
        }
        malformed()
    }

    private fun literal(text: String) {
        if (!input.startsWith(text, index)) malformed()
        index += text.length
    }

    private fun numberToken() {
        take('-')
        if (!take('0')) {
            if (peek() !in '1'..'9') malformed()
            while (peek() in '0'..'9') index++
        }
        if (take('.')) {
            if (peek() !in '0'..'9') malformed()
            while (peek() in '0'..'9') index++
        }
        if (take('e') || take('E')) {
            if (!take('+')) take('-')
            if (peek() !in '0'..'9') malformed()
            while (peek() in '0'..'9') index++
        }
    }

    private fun skipWhite() {
        while (peek() == ' ' || peek() == '\t' || peek() == '\r' || peek() == '\n') index++
    }

    private fun peek(): Char = input.getOrElse(index) { '\u0000' }

    private fun take(c: Char): Boolean {
        if (peek() != c) return false
        index++
        return true
    }

    private fun need(c: Char) { if (!take(c)) malformed() }

    private fun malformed(): Nothing = reject(SourceCatalogRejectReason.MALFORMED)
}
