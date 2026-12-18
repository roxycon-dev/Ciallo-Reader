package com.example.source.impl

import com.example.source.SourceException
import com.example.source.SourceNetworkPolicy
import com.example.source.SourceResponse
import com.example.source.executeCancellable
import com.example.source.readNovelHtml
import com.example.source.sync.ManagedSourceCatalogDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Selectors do not provide a URL or alter an HTTP request. Reuse only the
 * canonical, same-book GET paths from the APK implementation and disable all
 * redirects/credentials/cookies for the remote-selector path.
 */
internal class ManagedPublicHtmlClient(
    private val site: WebNovelSite,
    home: HttpUrl,
    testClient: OkHttpClient? = null,
) {
    init {
        require(site.sourceId in ManagedSourceCatalogDecoder.publicHtmlSourceIds &&
            home.isHttps && home.host == site.host && home.port == 443)
    }

    private val homeRef = home.toString()
    private val domain = home.host
    private val client = (testClient?.newBuilder() ?: OkHttpClient.Builder())
        .followRedirects(false)
        .followSslRedirects(false)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        .proxy(Proxy.NO_PROXY)
        .cache(null)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname != domain) throw UnknownHostException("Unexpected public source domain")
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty()) throw UnknownHostException("Public source did not resolve")
                try {
                    addresses.forEach { SourceNetworkPolicy.checkAddress(hostname, it, null) }
                } catch (_: IllegalArgumentException) {
                    throw UnknownHostException("Public source resolved to a non-public address")
                }
                return addresses
            }
        })
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    // Canonical paths for this APK adapter, not patterns supplied by the catalog.
    private val bookDirectoryPath = if (site == WebNovelSite.SUDUGU)
        Regex("/[0-9]{1,20}/(?:[1-9][0-9]{0,2})?")
    else site.bookPath

    suspend fun page(url: HttpUrl, directory: Boolean): Document = withContext(Dispatchers.IO) {
        require(url.isHttps && url.host == domain && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
        require(url.encodedPath.length <= 128)
        require(if (directory) bookDirectoryPath.matches(url.encodedPath) && url.encodedQuery == null
            else site.chapterPath.matches(url.encodedPath) &&
                (url.encodedQuery == null || url.novelPageNumber()?.let { it in 1..128 } == true))
        val request = Request.Builder().url(url).get()
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Referer", homeRef)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36")
            .build()
        client.newCall(request).executeCancellable().use { response ->
            if (response.code != 200 || response.request.url != url) {
                throw SourceException.NetworkError("Public source HTTP ${response.code}")
            }
            val media = response.body?.contentType()
            require(media?.let { it.type + "/" + it.subtype } in setOf("text/html", "application/xhtml+xml")) {
                "Expected public source HTML"
            }
            val html = response.readNovelHtml(6 * 1024 * 1024)
            SourceResponse.problem(html)?.let { throw SourceException.NetworkError(it) }
            Jsoup.parse(html, url.toString())
        }
    }
}
