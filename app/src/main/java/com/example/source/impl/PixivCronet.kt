package com.example.source.impl

import android.content.Context
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.PixivDns
import com.example.source.network.ProxyMode
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.DnsOptions
import org.chromium.net.ExperimentalCronetEngine
import org.chromium.net.QuicOptions
import org.chromium.net.UploadDataProviders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Pixiv direct transport over Cronet QUIC/HTTP3.
 *
 * Pixez's mainland-direct mode (HTTP/3) reaches Pixiv's Cloudflare edges over QUIC.
 * QUIC encrypts the TLS ClientHello (including SNI), so it survives SNI-based blocking
 * while certificate verification and SNI validation stay fully enabled. TCP/TLS to the
 * same edge addresses (handled by [PixivDns] + OkHttp) works only where SNI is not blocked.
 */
internal object PixivCronet {
    private val hosts = listOf(
        "app-api.pixiv.net",
        "oauth.secure.pixiv.net",
        "accounts.pixiv.net",
        "i.pximg.net",
        "s.pximg.net",
        "www.pixiv.net",
        "pixiv.net",
    )
    private val edgeAddresses = listOf("104.18.10.118", "104.18.11.118", "104.18.42.239", "172.64.145.1")

    @Volatile private var appContext: Context? = null
    private val engines = arrayOfNulls<CronetEngine>(edgeAddresses.size)
    private val executor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "pixiv-cronet").apply { isDaemon = true }
    }

    data class Result(val status: Int, val headers: List<Pair<String, String>>, val body: ByteArray, val protocol: String)

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isAvailable(): Boolean = appContext != null

    private fun engine(index: Int): CronetEngine? {
        engines[index]?.let { return it }
        val context = appContext ?: return null
        synchronized(this) {
            engines[index]?.let { return it }
            val built: CronetEngine? = try {
                val address = edgeAddresses[index]
                val rules = hosts.joinToString(", ") { "MAP " + it + " " + address }
                val experimental = JSONObject()
                    .put("HostResolverRules", JSONObject().put("host_resolver_rules", rules))
                    .toString()
                val quicBuilder = QuicOptions.builder()
                for (host in hosts) quicBuilder.addAllowedQuicHost(host)
                quicBuilder.retryWithoutAltSvcOnQuicErrors(true)
                quicBuilder.enableTlsZeroRtt(false)
                quicBuilder.setCryptoHandshakeTimeoutSeconds(6)
                quicBuilder.setPreCryptoHandshakeIdleTimeoutSeconds(6)
                quicBuilder.setIdleConnectionTimeoutSeconds(60)
                val dns = DnsOptions.builder().useBuiltInDnsResolver(true).build()
                val builder = ExperimentalCronetEngine.Builder(context)
                builder.setExperimentalOptions(experimental)
                builder.enableQuic(true)
                builder.enableHttp2(true)
                builder.enableBrotli(true)
                builder.setUserAgent("PixivAndroidApp/5.0.166 (Android 13; Pixel 6)")
                builder.setQuicOptions(quicBuilder.build())
                builder.setDnsOptions(dns)
                for (host in hosts) builder.addQuicHint(host, 443, 443)
                builder.build()
            } catch (e: Exception) {
                null
            }
            engines[index] = built
            return built
        }
    }

    /** Blocking request for the OkHttp interceptor; tries each verified Cloudflare edge in turn. */
    @Throws(IOException::class)
    fun execute(url: String, method: String, headers: List<Pair<String, String>>, body: ByteArray?): Result {
        var lastError: Exception? = null
        for (index in edgeAddresses.indices) {
            val engine = engine(index) ?: continue
            try {
                return executeOnce(engine, url, method, headers, body)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("Pixiv HTTP/3 直连失败" + (lastError?.message?.let { "：$it" } ?: ""), lastError)
    }

    private fun executeOnce(
        engine: CronetEngine,
        url: String,
        method: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
    ): Result {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Result?>()
        val failure = AtomicReference<String?>()
        val output = ByteArrayOutputStream()
        val responseHeaders = ArrayList<Pair<String, String>>()
        var negotiated = ""

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                request.followRedirect()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                info.allHeadersAsList.forEach { entry -> responseHeaders += entry.key to entry.value }
                negotiated = info.negotiatedProtocol.orEmpty()
                val buffer = ByteBuffer.allocateDirect(64 * 1024)
                request.read(buffer)
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
                buffer.flip()
                synchronized(output) {
                    if (buffer.hasRemaining()) {
                        val chunk = ByteArray(buffer.remaining())
                        buffer.get(chunk)
                        output.write(chunk)
                    }
                }
                buffer.clear()
                request.read(buffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                result.set(Result(info.httpStatusCode, responseHeaders.toList(), synchronized(output) { output.toByteArray() }, negotiated))
                latch.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
                failure.set(error.message ?: error.javaClass.simpleName)
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                failure.set("cancelled")
                latch.countDown()
            }
        }
        val builder = engine.newUrlRequestBuilder(url, callback, executor).setHttpMethod(method).disableCache()
        headers.forEach { (name, value) ->
            if (!name.equals("Accept-Encoding", true) && !name.equals("Content-Length", true) && !name.equals("Host", true)) {
                builder.addHeader(name, value)
            }
        }
        if (body != null && method != "GET" && method != "HEAD") {
            builder.setUploadDataProvider(UploadDataProviders.create(body), executor)
        }
        val request = builder.build()
        request.start()
        val finished = latch.await(20, TimeUnit.SECONDS)
        if (!finished) {
            runCatching { request.cancel() }
            throw IOException("Pixiv HTTP/3 请求超时")
        }
        failure.get()?.let { throw IOException(it) }
        return result.get() ?: throw IOException("Pixiv HTTP/3 无响应")
    }
}

/** Routes Pixiv hosts through Cronet QUIC; leaves every other host on the normal OkHttp path. */
internal object PixivCronetInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host.lowercase()
        if (PixivDns.addressesFor(host) == null || !PixivCronet.isAvailable()) return chain.proceed(request)
        val settings = GlobalNetworkPolicy.settings()
        // Explicit user proxies keep the configured proxy path.
        if (settings.proxyMode == ProxyMode.HTTP || settings.proxyMode == ProxyMode.SOCKS5) return chain.proceed(request)
        val bodyBytes = request.body?.let { body ->
            val buffer = okio.Buffer()
            body.writeTo(buffer)
            buffer.readByteArray()
        }
        return try {
            val result = PixivCronet.execute(
                request.url.toString(), request.method,
                request.headers.map { it.first to it.second }, bodyBytes,
            )
            val outHeaders = Headers.Builder()
            var contentType: String? = null
            result.headers.forEach { (name, value) ->
                when {
                    name.equals("Content-Type", true) -> contentType = value
                    name.equals("Content-Encoding", true) || name.equals("Content-Length", true) ||
                        name.equals("Transfer-Encoding", true) || name.equals("Connection", true) -> Unit
                    else -> outHeaders.add(name, value)
                }
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_2)
                .code(result.status)
                .message(if (result.protocol.isNotBlank()) result.protocol else "OK")
                .headers(outHeaders.build())
                .body(result.body.toResponseBody(contentType?.toMediaTypeOrNull()))
                .build()
        } catch (e: IOException) {
            // If QUIC is unavailable on this network, fall back to the existing OkHttp path
            // (pinned DNS + normal TLS validation, which may still work via a proxy).
            try {
                chain.proceed(request)
            } catch (_: IOException) {
                throw e
            }
        }
    }
}
