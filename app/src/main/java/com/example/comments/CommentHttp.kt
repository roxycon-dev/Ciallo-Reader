package com.example.comments

import android.os.SystemClock
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicLong

internal suspend fun <T> commentResult(label: String, block: suspend () -> T): SourceResult<T> = try {
    SourceResult.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: SourceException) {
    currentCoroutineContext().ensureActive()
    SourceResult.Error(e)
} catch (_: org.json.JSONException) {
    currentCoroutineContext().ensureActive()
    SourceResult.Error(SourceException.ParseError("${label}响应格式异常"))
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    SourceResult.Error(SourceException.NetworkError("${label}暂时无法加载，请稍后重试", e))
}

internal fun SourceResult<*>.isCredentialError(): Boolean {
    val error = (this as? SourceResult.Error)?.exception
    return error == SourceException.LoginRequired ||
        error is SourceException.LoginError && error.kind == SourceException.LoginFailureKind.CREDENTIALS
}

internal fun <T> SourceResult<T>.commentValue(): T = when (this) {
    is SourceResult.Success -> data
    is SourceResult.Error -> {
        (exception.cause as? CancellationException)?.let { throw it }
        throw exception
    }
}

internal const val COMMENT_MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

internal const val COMMENT_DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

private const val DEFAULT_MAX_BYTES = 2L * 1024 * 1024

internal fun isNumericCommentId(value: String): Boolean =
    value.all { it in '0'..'9' } && (value.toLongOrNull() ?: 0) > 0

internal fun requireNumericCommentId(value: String, label: String): String =
    value.takeIf(::isNumericCommentId) ?: throw SourceException.ParseError("${label}条目 ID 无效")

internal fun commentPageNumber(cursor: String?, label: String): Int =
    if (cursor == null) 1 else cursor.toIntOrNull()?.takeIf { it in 2 until Int.MAX_VALUE }
        ?: throw SourceException.ParseError("${label}分页游标无效")

internal class CommentHttp(
    client: OkHttpClient,
    private val label: String,
    private val minimumIntervalMs: Long = 400,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    concurrency: Int = 1,
    private val retryUpstream: Boolean = false,
) {
    private val http = client.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val mutex = Mutex()
    private var nextRequestAt = 0L
    private var blockedUntil = 0L
    private var blockedError: SourceException? = null
    private val credentialRevision = AtomicLong()
    private var blockedRevision = 0L
    private val requests = Semaphore(concurrency)
    private val backoffLock = Any()

    fun credentialsChanged() { credentialRevision.incrementAndGet() }

    suspend fun json(
        request: Request, checkServiceCodes: Boolean = true, maxBytes: Long = DEFAULT_MAX_BYTES,
    ): JSONObject = read(request, maxBytes) { bytes, revision, _ ->
        val raw = bytes.toString(Charsets.UTF_8).trim()
        if (raw.isEmpty() || raw.startsWith('<')) {
            val error = SourceException.ParseError("${label}返回空响应或验证页面，请稍后重试")
            pause(error, 60, revision)
            throw error
        }
        JSONObject(raw).also { json ->
            val codes = listOf("errcode", "code", "status_code", "status").mapNotNull(json::intOrNull)
            if (429 in codes) {
                val error = rateLimited()
                pause(error, 60, revision)
                throw error
            }
            if (checkServiceCodes && 401 in codes) throw SourceException.LoginError(
                SourceException.LoginFailureKind.CREDENTIALS, "${label}授权无效或已过期",
            )
            if (checkServiceCodes && (403 in codes || 515 in codes)) {
                val error = SourceException.ParseError("${label}拒绝访问或需要站点验证，请稍后重试")
                pause(error, 60, revision)
                throw error
            }
        }
    }

    suspend fun html(request: Request, charset: Charset, maxBytes: Long = DEFAULT_MAX_BYTES): String =
        read(request, maxBytes) { bytes, _, _ -> bytes.toString(charset) }

    suspend fun htmlWithHeaders(
        request: Request, charset: Charset, maxBytes: Long = DEFAULT_MAX_BYTES,
    ): Pair<String, Headers> = read(request, maxBytes) { bytes, _, headers -> bytes.toString(charset) to headers }

    private suspend fun <T> read(
        request: Request, maxBytes: Long = DEFAULT_MAX_BYTES, decode: (ByteArray, Long, Headers) -> T,
    ): T {
        val revision = credentialRevision.get()
        return withContext(Dispatchers.IO) {
            requests.withPermit {
                mutex.withLock {
                    delay((nextRequestAt - clock()).coerceAtLeast(0))
                    synchronized(backoffLock) {
                        val backoff = blockedError
                        if (clock() < blockedUntil && (blockedRevision == revision || backoff is SourceException.LoginError)) {
                            throw checkNotNull(backoff)
                        }
                    }
                    nextRequestAt = clock() + minimumIntervalMs
                }
                http.newCall(request).executeCancellable().use { response ->
                    if (response.code == 401) throw SourceException.LoginError(
                        SourceException.LoginFailureKind.CREDENTIALS, "${label}授权无效或已过期",
                    )
                    if (response.code == 429 || response.code == 403 || response.code == 515) {
                        val error = if (response.code == 429) rateLimited() else
                            SourceException.ParseError("${label}拒绝访问或需要站点验证，请稍后重试")
                        pause(error, response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 600) ?: 60, revision)
                        throw error
                    }
                    if (retryUpstream && response.code in 500..599 && response.code != 515) {
                        throw IOException("$label HTTP ${response.code}")
                    }
                    if (!response.isSuccessful) throw SourceException.NetworkError("${label}暂时不可用（HTTP ${response.code}）")
                    val body = response.body?.source()
                    if (body == null || body.request(maxBytes + 1)) {
                        throw SourceException.ParseError("${label}响应为空或过大")
                    }
                    decode(body.readByteArray(), revision, response.headers)
                }
            }
        }
    }

    private fun pause(error: SourceException, seconds: Long, revision: Long) = synchronized(backoffLock) {
        blockedError = error
        blockedUntil = clock() + seconds * 1_000
        blockedRevision = revision
    }

    private fun rateLimited() = SourceException.LoginError(
        SourceException.LoginFailureKind.RATE_LIMITED, "${label}请求过于频繁，请稍后再试",
    )
}
