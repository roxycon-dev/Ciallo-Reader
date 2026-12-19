package com.example.source.impl

import com.example.source.SourceException
import com.example.source.SourceNetworkPolicy
import com.example.source.SourceResponse
import com.example.source.executeCancellable
import com.example.source.readNovelHtml
import com.example.source.readSourceText
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.decodeUtf8
import com.example.source.sync.readCatalogBounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/** Catalog rules never use a source's regular cookie jar, custom proxy or credentials. */
internal class ManagedNativeNovelTransport(
    private val hosts: Set<String>,
    testClient: OkHttpClient? = null,
    private val userAgent: String = DEFAULT_USER_AGENT,
) {
    private val client = (testClient?.newBuilder() ?: OkHttpClient.Builder())
        .followRedirects(false).followSslRedirects(false)
        .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES).proxy(Proxy.NO_PROXY).cache(null)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname !in hosts) throw UnknownHostException("Unexpected native novel host")
                val answers = Dns.SYSTEM.lookup(hostname)
                if (answers.isEmpty()) throw UnknownHostException("Native novel did not resolve")
                try {
                    answers.forEach {
                        SourceNetworkPolicy.checkAddress(hostname, it, null)
                        require(isManagedNovelPublicAddress(it)) { "Non-global native novel address" }
                    }
                }
                catch (_: IllegalArgumentException) { throw UnknownHostException("Native novel resolved to a non-public address") }
                return answers
            }
        })
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
        .build()

    private suspend fun <T> fetch(
        url: HttpUrl, expectJson: Boolean, form: FormBody? = null, allowTextJson: Boolean = false, jsonp: Boolean = false,
        sfPublicLatest: Boolean = false,
        suduguSingleResult: Boolean = false,
        decode: (okhttp3.Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        require(url.isHttps && url.port == 443 && url.host in hosts && url.username.isEmpty() &&
            url.password.isEmpty() && url.fragment == null && url.encodedPath.length <= 384 &&
            (url.encodedQuery?.length ?: 0) <= 2048) { "Unexpected native novel URL" }
        val request = Request.Builder().url(url)
            .header("User-Agent", userAgent)
            .header("Accept", if (expectJson) "application/json" else "text/html,application/xhtml+xml")
            .apply { if (form != null) post(form) }.build()
        client.newCall(request).executeCancellable().use { response ->
            if (response.request.url != url) throw SourceException.NetworkError("Native novel HTTP ${response.code}")
            if (suduguSingleResult && suduguPublicBookResult(url, response) != null) return@use decode(response)
            if (response.code != 200) throw SourceException.NetworkError("Native novel HTTP ${response.code}")
            val media = response.body?.contentType()?.let { "${it.type}/${it.subtype}" }
            val accepted = if (sfPublicLatest) setOf("application/json", "text/json", "text/plain", "text/html")
                else if (jsonp) setOf("application/javascript", "text/javascript", "application/json", "text/plain")
                else if (expectJson) setOf("application/json", "text/json") +
                (if (allowTextJson) setOf("text/plain") else emptySet()) else setOf("text/html", "application/xhtml+xml")
            require(media in accepted) { "Unexpected native novel response format" }
            decode(response)
        }
    }

    suspend fun json(url: HttpUrl, form: FormBody? = null, allowTextJson: Boolean = false): JSONObject =
        fetch(url, expectJson = true, form = form, allowTextJson = allowTextJson) {
            SourceResponse.jsonObject(it.readSourceText(6 * 1024 * 1024))
        }

    suspend fun jsonp(url: HttpUrl): String = fetch(url, expectJson = true, jsonp = true) {
        it.readSourceText(8 * 1024 * 1024)
    }

    /**
     * SF labels its anonymous native latest-list JSON array as text/html. The exception is tied to
     * the original site/path/query contract, not shared with configurable routes or JSONP.
     */
    suspend fun sfPublicLatest(url: HttpUrl): String {
        require(isSfPublicLatestRequest(url)) { "Unexpected SF latest list URL" }
        return fetch(url, expectJson = true, sfPublicLatest = true) { response ->
            val bytes = requireNotNull(response.body).byteStream().readCatalogBounded(512 * 1024)
            requireSfPublicLatestArray(decodeUtf8(bytes))
        }
    }

    suspend fun html(
        url: HttpUrl, fields: List<Pair<String, String>> = emptyList(), charset: Charset = Charsets.UTF_8,
    ): Document {
        val form = fields.takeIf { it.isNotEmpty() }?.let { values ->
            FormBody.Builder(charset).apply { values.forEach { (key, value) -> add(key, value) } }.build()
        }
        return fetch(url, expectJson = false, form = form) { openHtml(it, url) }
    }

    /** The public Sudugu search POST can hand off exactly one book instead of a results page. */
    suspend fun suduguPublicSearch(
        url: HttpUrl, fields: List<Pair<String, String>>, charset: Charset,
    ): ManagedSuduguSearchResult {
        require(isSuduguOriginalSearch(url) && fields.isNotEmpty())
        val form = FormBody.Builder(charset).apply { fields.forEach { (key, value) -> add(key, value) } }.build()
        return fetch(url, expectJson = false, form = form, suduguSingleResult = true) { response ->
            val book = suduguPublicBookResult(url, response)
            if (book != null) ManagedSuduguSearchResult.SingleBook(book)
            else ManagedSuduguSearchResult.ListPage(openHtml(response, url))
        }
    }

    private fun openHtml(response: okhttp3.Response, url: HttpUrl): Document {
        val body = response.readNovelHtml(6 * 1024 * 1024)
        SourceResponse.problem(body)?.let { message -> throw SourceException.NetworkError(message) }
        return Jsoup.parse(body, url.toString()).also(::requireManagedNovelOpenPage)
    }
}

internal sealed interface ManagedSuduguSearchResult {
    data class ListPage(val document: Document) : ManagedSuduguSearchResult
    data class SingleBook(val url: HttpUrl) : ManagedSuduguSearchResult
}

internal fun isSuduguOriginalSearch(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.host == "www.sudugu.cc" &&
        url.encodedPath == "/modules/article/search.php" && url.encodedQuery == null &&
        url.fragment == null && url.username.isEmpty() && url.password.isEmpty()

private val suduguBookLocation = Regex("(?:https://www[.]sudugu[.]cc)?/[1-9][0-9]{0,11}/")

private fun suduguPublicBookResult(url: HttpUrl, response: okhttp3.Response): HttpUrl? {
    if (!isSuduguOriginalSearch(url) || response.request.method != "POST" ||
        response.code != 302 || response.header("CF-Mitigated") != null) return null
    val target = response.headers("Location").singleOrNull()?.takeIf(suduguBookLocation::matches) ?: return null
    return url.resolve(target)?.takeIf {
        it.isHttps && it.port == 443 && it.host == url.host && it.encodedQuery == null &&
            it.fragment == null && it.username.isEmpty() && it.password.isEmpty()
    }
}

/** Excludes otherwise-unclassified special-use/transition routes from the app's general DNS policy. */
internal fun isManagedNovelPublicAddress(address: InetAddress): Boolean {
    val octets = address.address.map { it.toInt() and 255 }
    if (octets.size == 4) {
        val (a, b, c) = octets
        return a in 1..223 && a !in setOf(10, 127) &&
            !(a == 100 && b in 64..127) && !(a == 169 && b == 254) &&
            !(a == 172 && b in 16..31) && !(a == 192 && b == 168) &&
            !(a == 192 && b == 0 && c in setOf(0, 2)) && !(a == 192 && b == 88 && c == 99) &&
            !(a == 198 && b in 18..19) && !(a == 198 && b == 51 && c == 100) &&
            !(a == 203 && b == 0 && c == 113)
    }
    if (octets.size != 16 || octets[0] !in 0x20..0x3f) return false
    val (a, b, c, d) = octets
    return !(a == 0x20 && b == 0x02) && !(a == 0x20 && b == 0x01 && c < 2) &&
        !(a == 0x20 && b == 0x01 && c == 0x0d && d == 0xb8) &&
        !(a == 0x3f && b == 0xff && c < 16)
}

private const val ACCESS_GATE =
    ".vip-limit-wrap, .paywall, .lock-mask, [data-paywall=true], [data-need-pay=true], [data-locked=true], " +
    "[data-auth-required=true], [data-age-restricted=true], [data-premium=true], input[type=password], " +
    "input[name=captcha], #challenge-form, .cf-turnstile, .h-captcha, .g-recaptcha, .age-gate, .login-gate"

internal fun requireManagedNovelOpenPage(doc: Document) {
    require(doc.selectFirst(ACCESS_GATE) == null) { "The source requires verification or authorization" }
}

internal fun managedNovelVisible(element: Element): Boolean = managedNovelVisible(element, null)

internal fun managedNovelVisible(element: Element, publicResultForm: Element?): Boolean =
    (element.closest("form")?.let { it === publicResultForm } ?: true) &&
    element.closest("template, [hidden], [aria-hidden=true], [data-gated=true], .hidden, " +
        ".is-hidden, .visually-hidden, .sr-only, .recommend, .recommendations, .related, .promo, .advertisement") == null &&
        (sequenceOf(element) + element.parents().asSequence()).none {
            val style = it.attr("style").lowercase().filterNot(Char::isWhitespace)
            "display:none" in style || "visibility:hidden" in style
        }

/**
 * Bind managed covers/illustrations to their APK-owned HTTPS origin before
 * issuing the secure media route. A document's <base href> never controls it.
 */
internal fun managedNovelSameOriginAsset(home: HttpUrl, page: HttpUrl, raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.length in 1..2048 && !it.startsWith('#') &&
        it.none { ch -> ch.isISOControl() || ch == '\\' } } ?: return null
    val url = page.resolve(value)?.takeIf {
        it.host == home.host && it.port == home.port && it.scheme == home.scheme &&
            ManagedPublicTransfer.validEndpoint(it)
    } ?: return null
    return ManagedPublicTransfer.imageUrl(url)
}

internal fun Element.managedValue(profile: ManagedNativeNovel?, key: String): String? =
    profile?.get(key)?.let { selector ->
        select(selector).firstOrNull(::managedNovelVisible)?.text()?.trim()?.takeIf(String::isNotEmpty)
    }

internal fun Element.managedNode(profile: ManagedNativeNovel?, key: String): Element? =
    profile?.get(key)?.let { selector -> select(selector).firstOrNull(::managedNovelVisible) }

internal fun HttpUrl.Builder.useNativePath(profile: ManagedNativeNovel?, key: String): HttpUrl.Builder =
    apply { profile?.get(key)?.let(::encodedPath) }

private const val DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36"
