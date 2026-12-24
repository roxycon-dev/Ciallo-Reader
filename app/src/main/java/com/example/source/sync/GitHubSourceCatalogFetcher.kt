package com.example.source.sync

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request

fun interface SourceCatalogFetcher {
    @Throws(IOException::class)
    fun fetch(): ByteArray
}

/** Fixed public first-party publication channel. No app cookies, reusable headers, or auth. */
class GitHubSourceCatalogFetcher internal constructor(
    private val client: Call.Factory,
    private val urls: List<String>,
) : SourceCatalogFetcher {
    internal constructor(client: Call.Factory, url: String = CATALOG_URL) : this(client, listOf(url))

    constructor() : this(listOf(CATALOG_URL))

    internal constructor(runtime: Boolean) : this(if (runtime) RUNTIME_CATALOG_MIRROR_URLS else listOf(CATALOG_URL))

    private constructor(urls: List<String>) : this(OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build(), urls)

    @Volatile private var lastSuccessfulUrl: String? = null

    override fun fetch(): ByteArray = fetchFrom(urls, SourceCatalogLimits.PAYLOAD, rememberUrl = true)

    /** Only use the already successful, fixed v5 catalog mirror. A short metadata-only request
     * is best effort; it never changes the validated rule catalog or its network fallback. */
    internal fun fetchRuntimeVersion(): ByteArray {
        val catalogUrl = lastSuccessfulUrl?.takeIf { it in RUNTIME_CATALOG_MIRROR_URLS }
            ?: reject(SourceCatalogRejectReason.NETWORK)
        val versionUrl = catalogUrl.removeSuffix("catalog.json") + "version.json"
        return fetchFrom(listOf(versionUrl), SourceDisplayVersion.MAX_SIDECAR_BYTES, timeoutSeconds = 3L)
    }

    private fun fetchFrom(
        candidates: List<String>,
        maxBytes: Int,
        rememberUrl: Boolean = false,
        timeoutSeconds: Long? = null,
    ): ByteArray {
        var lastError: SourceCatalogRejected? = null
        for (url in candidates) {
            val request = Request.Builder().url(url)
                .header("Accept", "application/json, text/plain")
                .header("Cache-Control", "no-cache")
                .get().build()
            try {
                return client.newCall(request).also { call ->
                    timeoutSeconds?.let { call.timeout().timeout(it, TimeUnit.SECONDS) }
                }.execute().use { response ->
                    if (response.code != 200) {
                        throw SourceCatalogRejected(SourceCatalogRejectReason.HTTP_STATUS, response.code)
                    }
                    val body = response.body ?: reject(SourceCatalogRejectReason.NETWORK)
                    if (body.contentLength() > maxBytes) {
                        reject(SourceCatalogRejectReason.TOO_LARGE)
                    }
                    val bytes = body.byteStream().use { it.readCatalogBounded(maxBytes) }
                    if (rememberUrl) lastSuccessfulUrl = url
                    bytes
                }
            } catch (e: SourceCatalogRejected) {
                if (e.reason == SourceCatalogRejectReason.TOO_LARGE) throw e
                lastError = e
            } catch (error: IOException) {
                lastError = SourceCatalogRejected(SourceCatalogRejectReason.NETWORK, cause = error)
            }
        }
        throw lastError ?: SourceCatalogRejected(SourceCatalogRejectReason.NETWORK)
    }

    companion object {
        internal const val RUNTIME_CATALOG_URL =
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/main/runtime-v5/catalog.json"
        internal val RUNTIME_CATALOG_MIRROR_URLS = listOf(
            RUNTIME_CATALOG_URL,
            "https://roxycon-dev.github.io/Ciallo-Reader-Sources/runtime-v5/catalog.json",
            "https://gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/runtime-v5/catalog.json",
            "https://hk.gh-proxy.com/https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/main/runtime-v5/catalog.json",
            "https://jsd.onmicrosoft.cn/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://testingcf.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://fastly.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://gcore.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
            "https://cdn.jsdelivr.net/gh/roxycon-dev/Ciallo-Reader-Sources@main/runtime-v5/catalog.json",
        )
        const val CATALOG_URL =
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/channel/public/catalog.json"
    }
}
