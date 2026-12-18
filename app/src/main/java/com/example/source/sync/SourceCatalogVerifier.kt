package com.example.source.sync

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CancellationException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal object SourceCatalogLimits {
    const val ENVELOPE = 384 * 1024
    const val PAYLOAD = 256 * 1024
    const val SIGNATURE = 384
    const val STATE = 2 * ENVELOPE + 128
}

enum class SourceCatalogRejectReason {
    TOO_LARGE, MALFORMED, UNTRUSTED_KEY, BAD_SIGNATURE, INCOMPATIBLE,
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
    internal val envelope: ByteArray
)

/**
 * Verify the raw signing domain before reading source definitions. The decoder must perform
 * the application-specific, side-effect-free source schema check and return immutable data.
 */
class SourceCatalogVerifier<T>(
    trustedKeys: Map<String, PublicKey>,
    private val engine: Int = 1,
    private val decodeSources: (String) -> T
) {
    private val keys = trustedKeys.toMap()

    init {
        require(engine > 0)
        require(keys.size in 1..8 && keys.all { (id, key) ->
            id.matches(Regex("[a-z0-9-]{1,64}")) && key is RSAPublicKey &&
                key.modulus.bitLength() == 3072 && key.publicExponent.toLong() == 65537L &&
                key.publicExponent.bitLength() == 17
        })
    }

    fun verify(envelope: ByteArray): VerifiedSourceCatalog<T> {
        if (envelope.size > SourceCatalogLimits.ENVELOPE) reject(SourceCatalogRejectReason.TOO_LARGE)
        // Do not return or retain a caller-mutable array.
        val input = envelope.copyOf()
        val envelopeJson = decodeUtf8(input)
        val outer = StrictCatalogJson(envelopeJson).parseObject()
        if (outer.keys != setOf("format", "keyId", "payload", "signature") ||
            outer["format"]?.integerOrNull() != 1
        ) reject(SourceCatalogRejectReason.MALFORMED)
        val keyId = outer["keyId"]?.string ?: reject(SourceCatalogRejectReason.MALFORMED)
        val key = keys[keyId] ?: reject(SourceCatalogRejectReason.UNTRUSTED_KEY)
        val payload = canonicalBase64(outer["payload"]?.string, SourceCatalogLimits.PAYLOAD)
        val signature = canonicalBase64(outer["signature"]?.string, SourceCatalogLimits.SIGNATURE)
        if (signature.size != SourceCatalogLimits.SIGNATURE) {
            reject(SourceCatalogRejectReason.BAD_SIGNATURE)
        }
        val trusted = try {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(SIGNING_DOMAIN)
                update(payload)
                verify(signature)
            }
        } catch (_: java.security.GeneralSecurityException) {
            false
        }
        if (!trusted) reject(SourceCatalogRejectReason.BAD_SIGNATURE)

        val payloadJson = decodeUtf8(payload)
        val inner = StrictCatalogJson(payloadJson).parseObject()
        val revision = inner["revision"]?.integerOrNull()
        val minEngine = inner["minEngine"]?.integerOrNull()
        val maxEngine = inner["maxEngine"]?.integerOrNull()
        val sources = inner["sources"]
        if (inner.keys != setOf("schema", "channel", "revision", "minEngine", "maxEngine", "sources") ||
            inner["schema"]?.integerOrNull() != 1 || inner["channel"]?.string != "stable" ||
            revision == null || minEngine == null || maxEngine == null || maxEngine < minEngine ||
            sources == null || sources.kind != JsonKind.ARRAY
        ) reject(SourceCatalogRejectReason.MALFORMED)
        if (engine !in minEngine..maxEngine) reject(SourceCatalogRejectReason.INCOMPATIBLE)
        val checked = try {
            decodeSources(payloadJson.substring(sources.start, sources.end))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reject(SourceCatalogRejectReason.INVALID_SOURCES)
        }
        return VerifiedSourceCatalog(
            revision, minEngine, maxEngine, sha256(payload).hexLower(), checked, input
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun canonicalBase64(raw: String?, dataLimit: Int): ByteArray {
        if (raw == null || raw.isEmpty()) reject(SourceCatalogRejectReason.MALFORMED)
        if (raw.length > ((dataLimit + 2) / 3) * 4) reject(SourceCatalogRejectReason.TOO_LARGE)
        if (raw.length % 4 != 0 || raw.any { it !in 'A'..'Z' && it !in 'a'..'z' &&
                it !in '0'..'9' && it != '+' && it != '/' && it != '='
            }) reject(SourceCatalogRejectReason.MALFORMED)
        val data = try {
            Base64.Default.decode(raw)
        } catch (_: IllegalArgumentException) {
            reject(SourceCatalogRejectReason.MALFORMED)
        }
        if (data.size > dataLimit) reject(SourceCatalogRejectReason.TOO_LARGE)
        if (Base64.Default.encode(data) != raw) reject(SourceCatalogRejectReason.MALFORMED)
        return data
    }

    private companion object {
        val SIGNING_DOMAIN = "CIALLO-SOURCES-V1\n".toByteArray(Charsets.US_ASCII)
    }
}

internal fun reject(reason: SourceCatalogRejectReason): Nothing = throw SourceCatalogRejected(reason)

internal fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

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
