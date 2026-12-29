package com.example.data.listening

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.TimeoutCancellationException

internal enum class FailureKind { Timeout, Network, Http429, Http5xx, Http4xxFatal, Auth, Protocol, BadAudio, Unknown }

internal val FailureKind.isRetryable: Boolean
    get() = when (this) {
        FailureKind.Timeout, FailureKind.Network, FailureKind.Http429, FailureKind.Http5xx, FailureKind.Unknown -> true
        FailureKind.Http4xxFatal, FailureKind.Auth, FailureKind.Protocol, FailureKind.BadAudio -> false
    }

internal class SpeechHttpException(val code: Int, val retryAfterSec: Long? = null) : IOException("Speech HTTP $code")
internal class BadAudioException : IOException("接口返回的不是音频（请检查模型/音色）")

internal fun classify(t: Throwable): FailureKind = when (t) {
    is SpeechHttpException -> when (t.code) {
        401, 403 -> FailureKind.Auth
        429 -> FailureKind.Http429
        in 500..599 -> FailureKind.Http5xx
        in 400..499 -> FailureKind.Http4xxFatal
        else -> FailureKind.Protocol
    }
    is BadAudioException -> FailureKind.BadAudio
    is ProtocolException, is IllegalArgumentException -> FailureKind.Protocol
    is TimeoutException, is InterruptedIOException, is TimeoutCancellationException -> FailureKind.Timeout
    is IOException -> FailureKind.Network
    else -> FailureKind.Unknown
}

internal fun retryDelayMs(kind: FailureKind, attempt: Int, random: Double): Long? {
    if (!kind.isRetryable) return null
    val delay = longArrayOf(400, 1200, 3000).getOrNull(attempt) ?: return null
    return (delay * (.8 + .4 * random.coerceIn(0.0, 1.0))).toLong()
}

internal fun retryDelayMs(failure: Throwable, attempt: Int, random: Double): Long? {
    val delay = retryDelayMs(classify(failure), attempt, random) ?: return null
    return (failure as? SpeechHttpException)?.takeIf { it.code == 429 }?.retryAfterSec
        ?.coerceIn(0, 8)?.times(1000) ?: delay
}

internal fun isCustomAudio(bytes: ByteArray): Boolean =
    (0..minOf(16, bytes.size - 2)).firstOrNull { bytes[it] != 0.toByte() }?.let { index ->
        bytes[index].toInt() and 255 == 255 && bytes[index + 1].toInt() and 224 == 224
    } == true || bytes.hasSignature("ftyp", 4) || listOf("ID3", "RIFF", "OggS", "fLaC").any { bytes.hasSignature(it) }

private fun ByteArray.hasSignature(signature: String, offset: Int = 0): Boolean =
    size >= offset + signature.length && signature.indices.all { this[offset + it].toInt() == signature[it].code }
