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
    private val url: String = CATALOG_URL,
) : SourceCatalogFetcher {
    constructor() : this(CATALOG_URL)

    internal constructor(runtime: Boolean) : this(if (runtime) RUNTIME_CATALOG_URL else CATALOG_URL)

    private constructor(url: String) : this(OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build(), url)

    override fun fetch(): ByteArray {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json, text/plain")
            .header("Cache-Control", "no-cache")
            .get().build()
        try {
            return client.newCall(request).execute().use { response ->
                if (response.code != 200) {
                    throw SourceCatalogRejected(SourceCatalogRejectReason.HTTP_STATUS, response.code)
                }
                val body = response.body ?: reject(SourceCatalogRejectReason.NETWORK)
                if (body.contentLength() > SourceCatalogLimits.PAYLOAD) {
                    reject(SourceCatalogRejectReason.TOO_LARGE)
                }
                body.byteStream().use { it.readCatalogBounded(SourceCatalogLimits.PAYLOAD) }
            }
        } catch (e: SourceCatalogRejected) {
            throw e
        } catch (error: IOException) {
            throw SourceCatalogRejected(SourceCatalogRejectReason.NETWORK, cause = error)
        }
    }

    companion object {
        internal const val RUNTIME_CATALOG_URL =
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/main/runtime-v5/catalog.json"
        const val CATALOG_URL =
            "https://raw.githubusercontent.com/roxycon-dev/Ciallo-Reader-Sources/refs/heads/channel/public/catalog.json"
    }
}
