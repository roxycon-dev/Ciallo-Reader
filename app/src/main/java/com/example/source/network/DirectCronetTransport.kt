package com.example.source.network

import android.content.Context
import com.example.source.SourceNetworkPolicy
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
import java.net.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Generic direct transport over embedded Cronet (QUIC/HTTP3 with automatic HTTP/2 fallback),
 * driven by [DirectRouteRegistry].
 *
 * Host resolution maps each QUIC-enabled route's host patterns onto its verified edge IPs
 * inside Cronet's `HostResolverRules` while keeping TLS certificate verification and SNI
 * validation strictly enabled.
 */
internal object DirectCronetTransport {
    private const val MAX_SLOTS = 4
    private const val MAX_REDIRECTS = 10
    private const val MAX_BODY_BYTES = 64L * 1024L * 1024L
    private const val REQUEST_TIMEOUT_MS = 8_000L
    private const val TOTAL_TIMEOUT_MS = 16_000L
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val STICKY_TTL_MS = 5 * 60_000L
    private const val SHUTDOWN_GRACE_SECONDS = 30L

    private data class StickyEdge(val index: Int, val expiresAt: Long)

    private class EnginePool(
        val generation: Long,
        val quicRoutes: List<DirectRouteEntry>,
        val maxSlots: Int,
        val engines: Array<CronetEngine?>,
    )

    data class Result(
        val status: Int,
        val headers: List<Pair<String, String>>,
        val body: ByteArray,
        val protocol: String,
        val finalUrl: String = "",
    )

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var poolHolder: EnginePool? = null

    private val listenerRegistered = AtomicBoolean(false)
    private val poolLock = Any()
    private val stickyEdges = ConcurrentHashMap<String, StickyEdge>()

    private val executor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "direct-cronet").apply { isDaemon = true }
    }
    private val shutdownScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "direct-cronet-gc").apply { isDaemon = true }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (listenerRegistered.compareAndSet(false, true)) {
            DirectRouteRegistry.addInvalidationListener { invalidate() }
        }
    }

    fun isAvailable(): Boolean = appContext != null

    /** Drops cached engines and sticky edge selection when the route table changes. */
    fun invalidate() {
        val old = synchronized(poolLock) {
            val previous = poolHolder
            poolHolder = null
            stickyEdges.clear()
            previous
        }
        if (old != null) {
            scheduleShutdown(old.engines)
        }
    }

    private fun scheduleShutdown(engines: Array<CronetEngine?>) {
        val toClose = engines.filterNotNull()
        if (toClose.isEmpty()) return
        shutdownScheduler.schedule({
            for (engine in toClose) {
                runCatching { engine.shutdown() }
            }
        }, SHUTDOWN_GRACE_SECONDS, TimeUnit.SECONDS)
    }

    private fun currentPool(): EnginePool? {
        val gen = DirectRouteRegistry.generation()
        val existing = poolHolder
        if (existing != null && existing.generation == gen) return existing
        var old: EnginePool? = null
        val created = synchronized(poolLock) {
            val again = poolHolder
            if (again != null && again.generation == gen) return@synchronized again
            old = again
            val quicRoutes = DirectRouteRegistry.activeTable().routes.filter { it.quicEnabled && it.edgeIps.isNotEmpty() }
            val slots = quicRoutes.maxOfOrNull { it.edgeIps.size }?.coerceAtMost(MAX_SLOTS) ?: 0
            val next = EnginePool(
                generation = gen,
                quicRoutes = quicRoutes,
                maxSlots = slots,
                engines = arrayOfNulls(slots),
            )
            poolHolder = next
            stickyEdges.clear()
            next
        }
        if (old != null && old !== created) {
            scheduleShutdown(old.engines)
        }
        return created
    }

    private fun engine(pool: EnginePool, slotIndex: Int): CronetEngine? {
        if (slotIndex !in 0 until pool.maxSlots) return null
        pool.engines[slotIndex]?.let { return it }
        val context = appContext ?: return null
        synchronized(poolLock) {
            pool.engines[slotIndex]?.let { return it }
            val built: CronetEngine? = try {
                val rules = ArrayList<String>()
                val hints = LinkedHashSet<String>()
                for (route in pool.quicRoutes) {
                    val edgeIp = route.edgeIps[slotIndex % route.edgeIps.size]
                    for (hostPattern in route.hosts) {
                        rules += "MAP ${DirectRouteRegistry.normalizeHost(hostPattern)} $edgeIp"
                    }
                    for (hint in route.quicHints) {
                        hints += DirectRouteRegistry.normalizeHost(hint)
                    }
                }
                if (rules.isEmpty()) return null
                val experimental = JSONObject()
                    .put("HostResolverRules", JSONObject().put("host_resolver_rules", rules.joinToString(", ")))
                    .toString()
                val quicBuilder = QuicOptions.builder()
                // Do NOT restrict allowedQuicHosts: DirectCronetTransport only handles QUIC-enabled
                // direct routes, and restricting allowedQuicHosts blocks QUIC on wildcard subdomains
                // and same-route redirect targets.
                quicBuilder.retryWithoutAltSvcOnQuicErrors(true)
                quicBuilder.enableTlsZeroRtt(false)
                quicBuilder.setCryptoHandshakeTimeoutSeconds(5)
                quicBuilder.setPreCryptoHandshakeIdleTimeoutSeconds(5)
                quicBuilder.setIdleConnectionTimeoutSeconds(60)
                val dns = DnsOptions.builder().useBuiltInDnsResolver(true).build()
                val builder = ExperimentalCronetEngine.Builder(context)
                builder.setExperimentalOptions(experimental)
                builder.enableQuic(true)
                builder.enableHttp2(true)
                builder.enableBrotli(true)
                builder.setUserAgent(DEFAULT_USER_AGENT)
                builder.setQuicOptions(quicBuilder.build())
                builder.setDnsOptions(dns)
                for (hint in hints) builder.addQuicHint(hint, 443, 443)
                builder.build()
            } catch (_: Exception) {
                null
            }
            pool.engines[slotIndex] = built
            return built
        }
    }

    internal fun isHopByHopOrRestrictedHeader(name: String): Boolean =
        name.equals("Accept-Encoding", true) ||
            name.equals("Content-Length", true) ||
            name.equals("Host", true) ||
            name.equals("Connection", true) ||
            name.equals("Keep-Alive", true) ||
            name.equals("Proxy-Connection", true) ||
            name.equals("Transfer-Encoding", true) ||
            name.equals("Upgrade", true) ||
            name.equals("TE", true)

    /** Blocking request through Cronet; tries sticky edge first, then remaining route edges. */
    @Throws(IOException::class)
    fun execute(
        route: DirectRouteEntry,
        url: String,
        method: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        isCanceled: () -> Boolean = { false },
    ): Result {
        if (!url.startsWith("https://", ignoreCase = true)) {
            throw IOException("Direct Cronet transport only accepts HTTPS URLs")
        }
        val pool = currentPool() ?: throw IOException("Direct Cronet transport unavailable")
        if (pool.maxSlots <= 0) throw IOException("No QUIC direct routes configured")

        val slotOrder = buildSlotOrder(route, pool.maxSlots)
        val overallDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MS)
        var lastError: Exception? = null
        for (slot in slotOrder) {
            if (isCanceled()) throw IOException("cancelled")
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(overallDeadline - System.nanoTime())
            if (remainingMs <= 500L) break
            val cronet = engine(pool, slot) ?: continue
            try {
                val result = executeOnce(
                    cronet,
                    route,
                    url,
                    method,
                    headers,
                    body,
                    isCanceled,
                    minOf(REQUEST_TIMEOUT_MS, remainingMs),
                )
                stickyEdges[route.id] = StickyEdge(slot, System.currentTimeMillis() + STICKY_TTL_MS)
                return result
            } catch (e: IOException) {
                if (isCanceled()) throw e
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("直连增强通道失败（${route.id}）" + (lastError?.message?.let { "：$it" } ?: ""), lastError)
    }

    private fun buildSlotOrder(route: DirectRouteEntry, maxSlots: Int): List<Int> {
        val slots = (0 until minOf(route.edgeIps.size, maxSlots)).toList()
        val sticky = stickyEdges[route.id]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.index
        return if (sticky != null && sticky in slots) {
            listOf(sticky) + slots.filterNot { it == sticky }
        } else {
            slots
        }
    }

    private fun executeOnce(
        engine: CronetEngine,
        route: DirectRouteEntry,
        url: String,
        method: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        isCanceled: () -> Boolean,
        timeoutMs: Long = REQUEST_TIMEOUT_MS,
    ): Result {
        val originalHost = url.toHttpUrlOrNull()?.host?.let(DirectRouteRegistry::normalizeHost)
            ?: throw IOException("Invalid URL host")
        val hasCredentials = headers.any { (name, value) ->
            value.isNotBlank() && (
                name.equals("Cookie", true) ||
                    name.equals("Authorization", true) ||
                    name.equals("Proxy-Authorization", true)
                )
        }
        val hasSensitiveAuth = headers.any { (name, value) ->
            value.isNotBlank() && (name.equals("Cookie", true) || name.equals("Authorization", true))
        }

        val latch = CountDownLatch(1)
        val result = AtomicReference<Result?>()
        val failure = AtomicReference<String?>()
        val output = ByteArrayOutputStream()
        val responseHeaders = ArrayList<Pair<String, String>>()
        var negotiated = ""
        var redirectCount = 0

        val callback = object : UrlRequest.Callback() {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                try {
                    if (++redirectCount > MAX_REDIRECTS) {
                        throw IOException("Too many redirects")
                    }
                    val target = newLocationUrl.toHttpUrlOrNull()
                        ?: throw IOException("Invalid redirect URL")
                    SourceNetworkPolicy.check(target, null)
                    if (!target.isHttps && hasCredentials) {
                        throw IOException("非 HTTPS 图片或书源地址不能携带登录凭据")
                    }
                    val targetHost = DirectRouteRegistry.normalizeHost(target.host)
                    if (hasSensitiveAuth && targetHost != originalHost &&
                        DirectRouteRegistry.match(targetHost)?.id != route.id
                    ) {
                        throw IOException("Cross-route redirect with credentials delegated to fallback")
                    }
                    request.followRedirect()
                } catch (e: Exception) {
                    failure.set(e.message ?: e.javaClass.simpleName)
                    runCatching { request.cancel() }
                    latch.countDown()
                }
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                synchronized(responseHeaders) {
                    info.allHeadersAsList.forEach { entry -> responseHeaders += entry.key to entry.value }
                }
                negotiated = info.negotiatedProtocol.orEmpty()
                request.read(ByteBuffer.allocateDirect(64 * 1024))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
                buffer.flip()
                val overflow = synchronized(output) {
                    val remaining = buffer.remaining()
                    if (output.size().toLong() + remaining > MAX_BODY_BYTES) {
                        true
                    } else {
                        if (remaining > 0) {
                            val chunk = ByteArray(remaining)
                            buffer.get(chunk)
                            output.write(chunk)
                        }
                        false
                    }
                }
                if (overflow) {
                    failure.set("响应体超过 64 MiB 限制")
                    runCatching { request.cancel() }
                    latch.countDown()
                    return
                }
                buffer.clear()
                request.read(buffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                val headersSnapshot = synchronized(responseHeaders) { responseHeaders.toList() }
                val bytes = synchronized(output) { output.toByteArray() }
                result.set(Result(info.httpStatusCode, headersSnapshot, bytes, negotiated, info.url.orEmpty()))
                latch.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
                failure.set(error.message ?: error.javaClass.simpleName)
                latch.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                failure.compareAndSet(null, "cancelled")
                latch.countDown()
            }
        }

        val builder = engine.newUrlRequestBuilder(url, callback, executor)
            .setHttpMethod(method)
            .disableCache()
        headers.forEach { (name, value) ->
            if (!isHopByHopOrRestrictedHeader(name)) {
                builder.addHeader(name, value)
            }
        }
        if (body != null && method != "GET" && method != "HEAD") {
            builder.setUploadDataProvider(UploadDataProviders.create(body), executor)
        }
        val request = builder.build()
        request.start()

        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!latch.await(200, TimeUnit.MILLISECONDS)) {
            if (isCanceled()) {
                runCatching { request.cancel() }
                throw IOException("cancelled")
            }
            if (System.nanoTime() >= deadline) {
                runCatching { request.cancel() }
                throw IOException("直连增强请求超时（${route.id}）")
            }
        }
        failure.get()?.let { throw IOException(it) }
        return result.get() ?: throw IOException("直连增强无响应（${route.id}）")
    }
}

/**
 * Routes HTTPS hosts matching a QUIC-enabled entry in [DirectRouteRegistry] through
 * [DirectCronetTransport]. Leaves non-matching hosts, plaintext HTTP, DNS-only fallback
 * routes, and proxied sessions completely untouched on the normal OkHttp path.
 */
internal class DirectRouteInterceptor(
    private val settingsProvider: () -> NetworkSettings = GlobalNetworkPolicy::settings,
    private val systemProxyProvider: () -> Proxy? = GlobalNetworkPolicy::activeSystemProxy,
    private val transportAvailable: () -> Boolean = DirectCronetTransport::isAvailable,
    private val executor: (
        route: DirectRouteEntry,
        url: String,
        method: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        isCanceled: () -> Boolean,
    ) -> DirectCronetTransport.Result = DirectCronetTransport::execute,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isHttps) return chain.proceed(request)
        val route = DirectRouteRegistry.match(request.url.host)
        if (route == null || !route.quicEnabled || !transportAvailable()) return chain.proceed(request)
        if (shouldBypass(settingsProvider(), systemProxyProvider())) return chain.proceed(request)

        val requestHeaders = ArrayList<Pair<String, String>>(request.headers.size + 1)
        request.headers.forEach { requestHeaders += it.first to it.second }
        val bodyContentType = request.body?.contentType()
        if (bodyContentType != null && requestHeaders.none { it.first.equals("Content-Type", true) }) {
            requestHeaders += "Content-Type" to bodyContentType.toString()
        }
        val bodyBytes = request.body?.let { body ->
            val buffer = okio.Buffer()
            body.writeTo(buffer)
            buffer.readByteArray()
        }
        return try {
            val result = executor(
                route,
                request.url.toString(),
                request.method,
                requestHeaders,
                bodyBytes,
                { chain.call().isCanceled() },
            )
            val outHeaders = Headers.Builder()
            var contentType: String? = null
            result.headers.forEach { (name, value) ->
                when {
                    name.equals("Content-Type", true) -> contentType = value
                    name.equals("Content-Encoding", true) ||
                        name.equals("Content-Length", true) ||
                        name.equals("Transfer-Encoding", true) ||
                        name.equals("Connection", true) -> Unit
                    else -> outHeaders.add(name, value)
                }
            }
            val finalRequest = result.finalUrl.toHttpUrlOrNull()
                ?.takeIf { it.isHttps }
                ?.let { request.newBuilder().url(it).build() }
                ?: request
            val protocol = if (result.protocol.equals("http/1.1", true)) Protocol.HTTP_1_1 else Protocol.HTTP_2
            Response.Builder()
                .request(finalRequest)
                .protocol(protocol)
                .code(result.status)
                .message(result.protocol.ifBlank { "OK" })
                .headers(outHeaders.build())
                .body(result.body.toResponseBody(contentType?.toMediaTypeOrNull()))
                .build()
        } catch (e: IOException) {
            if (chain.call().isCanceled()) throw e
            // Fall back to OkHttp (edge DNS + strict TLS validation) if Cronet fails.
            try {
                chain.proceed(request)
            } catch (_: IOException) {
                throw e
            }
        }
    }

    companion object : Interceptor by DirectRouteInterceptor() {
        /**
         * Explicit HTTP/SOCKS5 proxies always bypass direct routing.
         * SYSTEM mode bypasses only when an active system proxy is actually configured,
         * preserving direct enhancement for the default SYSTEM-without-proxy configuration.
         */
        fun shouldBypass(
            settings: NetworkSettings = GlobalNetworkPolicy.settings(),
            activeSystemProxy: Proxy? = GlobalNetworkPolicy.activeSystemProxy(),
        ): Boolean = when (settings.proxyMode) {
            ProxyMode.HTTP, ProxyMode.SOCKS5 -> true
            ProxyMode.SYSTEM -> activeSystemProxy != null && activeSystemProxy != Proxy.NO_PROXY
            ProxyMode.DIRECT -> false
        }
    }
}
