package com.example.source

import com.example.i18n.tr

import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer

/** Parent cancellation closes blocked socket reads; response close removes the hook. */
internal suspend fun Call.executeCancellable(): Response = executeWithCancellation(currentCoroutineContext()[Job])

@OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
internal fun Call.executeWithCancellation(job: Job?):Response {
    job?.ensureActive()
    val call=this
    val handle=job?.invokeOnCompletion(onCancelling=true,invokeImmediately=true) { cause ->
        if(cause!=null) call.cancel()
    }
    try {
        val response=execute()
        try { job?.ensureActive() } catch(e:Exception) { response.close(); throw e }
        val body=response.body
        if(body==null) { handle?.dispose(); return response }
        val source=object:ForwardingSource(body.source()) {
            override fun close() { try { super.close() } finally { handle?.dispose() } }
        }.buffer()
        return response.newBuilder().body(object:ResponseBody() {
            override fun contentType()=body.contentType()
            override fun contentLength()=body.contentLength()
            override fun source()=source
        }).build()
    } catch(e:Exception) { handle?.dispose(); call.cancel(); job?.ensureActive(); throw e }
}

/** Share pool and dispatcher, keep per-source TLS, cookies and proxy configuration. */
internal object SharedHttpTransport {
    private val pool=okhttp3.ConnectionPool(8,5,java.util.concurrent.TimeUnit.MINUTES)
    private val dispatcher=okhttp3.Dispatcher().apply { maxRequests=32; maxRequestsPerHost=4 }
    internal fun evictConnections() { pool.evictAll() }
    fun builder():okhttp3.OkHttpClient.Builder=com.example.source.network.GlobalNetworkPolicy.apply(
        okhttp3.OkHttpClient.Builder()
            .connectionPool(pool)
            .dispatcher(dispatcher)
    )
        .addInterceptor(com.example.source.sync.ManagedPublicTransfer.interceptor)
        // Outermost application interceptor: turn low-level transport failures (both Cronet and OkHttp)
        // into messages that tell the reader which network-toolbox switch to try.
        .addInterceptor { chain ->
            try { chain.proceed(chain.request()) }
            catch (e: java.io.IOException) {
                val hint = com.example.source.network.NetworkErrorGuidance.message(e)
                // Keep certificate and hostname failures distinguishable in every locale.
                throw when (e) {
                    is javax.net.ssl.SSLHandshakeException -> javax.net.ssl.SSLHandshakeException(hint).apply { initCause(e) }
                    is javax.net.ssl.SSLPeerUnverifiedException -> javax.net.ssl.SSLPeerUnverifiedException(hint).apply { initCause(e) }
                    else -> java.io.IOException(hint, e)
                }
            }
        }
        // Let OkHttp negotiate/decode gzip. Script-supplied br/zstd prevented its
        // transparent decoding and exposed compressed bytes to text/JSON parsers.
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(if (request.header("Accept-Encoding").equals("identity", true)) request
                else request.newBuilder().removeHeader("Accept-Encoding").build())
        }
        // Route QUIC-enabled direct-route hosts through Cronet (SNI hidden inside QUIC); all other hosts pass through.
        // Callers that append custom request-mutating or response-decoding interceptors should call ensureDirectRouteLast().
        .addInterceptor(com.example.source.network.DirectRouteInterceptor)
        // Runs after cookie/application interceptors and on every redirect hop.
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            if (!request.url.isHttps && listOf("Cookie", "Authorization", "Proxy-Authorization")
                    .any { !request.header(it).isNullOrBlank() }) {
                throw java.io.IOException("非 HTTPS 图片或书源地址不能携带登录凭据")
            }
            chain.proceed(request)
        }
}

/**
 * Keeps [com.example.source.network.DirectRouteInterceptor] at the tail of application interceptors
 * so caller-installed interceptors (URL resolvers, UA/Cookie injectors, retries, image decryptors)
 * always run around Cronet direct transport instead of being short-circuited.
 */
internal fun okhttp3.OkHttpClient.Builder.ensureDirectRouteLast(): okhttp3.OkHttpClient.Builder {
    val list = interceptors()
    if (list.remove(com.example.source.network.DirectRouteInterceptor)) {
        list.add(com.example.source.network.DirectRouteInterceptor)
    }
    return this
}

internal object SourceNetworkPolicy {
    private fun privateAddress(address: java.net.InetAddress): Boolean {
        val raw=address.address
        return address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress ||
            (raw.size==16 && (raw[0].toInt() and 0xfe)==0xfc)
    }
    fun checkAddress(host: String, address: java.net.InetAddress, allowedPrivateHost: String?) {
        require(!privateAddress(address) || host.lowercase()==allowedPrivateHost) { tr("书源跳转或 DNS 指向未配置的内网地址") }
    }
    fun check(url:okhttp3.HttpUrl,allowedPrivateHost:String?) {
        require(url.scheme=="https" || url.scheme=="http") { tr("仅支持 HTTP/HTTPS 书源") }
        val host=url.host.lowercase()
        val local=host=="localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            host=="::1" || host=="0.0.0.0" || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\.").containsMatchIn(host)
        val ipv6Private=if(host.contains(':')) runCatching { privateAddress(java.net.InetAddress.getByName(host)) }.getOrDefault(true) else false
        require(!(local || ipv6Private) || host==allowedPrivateHost) { tr("书源规则尝试访问未配置的内网地址") }
    }
}
