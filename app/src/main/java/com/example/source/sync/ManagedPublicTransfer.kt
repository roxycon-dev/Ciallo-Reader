package com.example.source.sync

import com.example.source.SourceException
import com.example.source.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Node
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal object ManagedPublicHtmlTransport : ManagedPublicDocumentTransport {
    private const val MAX_HTML = 1L * 1024 * 1024
    private const val MAX_NODES = 24_000
    private const val MAX_DEPTH = 80

    override suspend fun json(url: HttpUrl): String = withContext(Dispatchers.IO) {
        val request = ManagedPublicTransfer.request(url, "application/json")
        ManagedPublicTransfer.client.newCall(request).executeCancellable().use { response ->
            val body = response.body ?: throw IOException("Empty JSON response")
            if (response.code != 200 || response.request.url != url || body.contentType()?.essence() != "application/json")
                throw IOException("Expected public JSON list")
            ManagedPublicTransfer.limit(body, MAX_HTML).string()
        }
    }

    override suspend fun page(url: HttpUrl): Document = withContext(Dispatchers.IO) {
        val request = ManagedPublicTransfer.request(url, "text/html,application/xhtml+xml")
        ManagedPublicTransfer.client.newCall(request).executeCancellable().use { response ->
            if (response.code != 200 || response.request.url != url)
                throw SourceException.NetworkError("Public source HTTP " + response.code)
            val body = response.body ?: throw IOException("Empty public source response")
            val media = body.contentType()
            if (media?.essence() !in setOf("text/html", "application/xhtml+xml"))
                throw IOException("Expected public source HTML")
            val limited = ManagedPublicTransfer.limit(body, MAX_HTML)
            // HTML encoding detection is handled by Jsoup; HTML <base> cannot affect request policy.
            val doc = limited.byteStream().use { Jsoup.parse(it, media?.charset()?.name(), url.toString()) }
            var nodes = 0
            NodeTraversor.traverse(object : NodeVisitor {
                override fun head(node: Node, depth: Int) {
                    if (++nodes > MAX_NODES || depth > MAX_DEPTH)
                        throw IOException("Public source HTML exceeds its structure budget")
                }
            }, doc)
            if (doc.body().childrenSize() == 0 && doc.body().text().isBlank())
                throw SourceException.ParseError("Public source HTML is empty")
            doc
        }
    }
}

/**
 * Enforce isolation on all repository-supplied image/file fetches, not only HTML requests.
 * A token resolves solely inside this dispatcher; a caller that does not support it can
 * never make a request to the target. This uses the platform TLS verifier and checks
 * exactly the DNS addresses OkHttp will connect to. No fallback or redirect is allowed.
 */
internal object ManagedPublicTransfer {
    private const val ROUTE_HOST = "public-source-media.invalid"
    private val endpoint = "https://$ROUTE_HOST/v1/".toHttpUrl()
    private const val MAX_IMAGE = 24L * 1024 * 1024
    private const val MAX_EBOOK = 64L * 1024 * 1024
    private const val UA = "Mozilla/5.0 (Android) CialloReader/PublicCatalog"

    internal val client by lazy { newClient(Dns.SYSTEM) }

    internal fun newClient(dns: Dns): OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        // Disable cross-origin multiplexing and automatic retries.
        .protocols(listOf(Protocol.HTTP_1_1))
        .retryOnConnectionFailure(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (!ManagedPublicAdapter.hostAllowed(hostname)) throw UnknownHostException("Invalid public host")
                val addresses = dns.lookup(hostname)
                if (addresses.isEmpty() || addresses.any { !addressAllowed(it) })
                    throw UnknownHostException("Public source returned a non-public DNS address")
                return addresses
            }
        })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    internal fun addressAllowed(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val raw = address.address
        val a = raw[0].toInt() and 255
        val b = raw[1].toInt() and 255
        val c = raw[2].toInt() and 255
        if (raw.size == 4) {
            return a !in setOf(0, 10, 127) && a < 224 &&
                !(a == 100 && b in 64..127) && !(a == 169 && b == 254) &&
                !(a == 172 && b in 16..31) && !(a == 192 && (b == 168 ||
                    b == 0 && c in setOf(0, 2) || b == 88 && c == 99)) &&
                !(a == 198 && (b in 18..19 || b == 51 && c == 100)) &&
                !(a == 203 && b == 0 && c == 113)
        }
        if (raw.size != 16 || (a and 0xe0) != 0x20) return false
        val d = raw[3].toInt() and 255
        // IETF reserved, documentation, and tunneling ranges; non-global and
        // IPv4 embedding outside 2000::/3 are already rejected above.
        return !(a == 0x20 && b == 0x01 && (c <= 0x01 || c == 0x0d && d == 0xb8)) &&
            !(a == 0x20 && b == 0x02) && !(a == 0x3f && b == 0xff && (c and 0xf0) == 0)
    }

    internal fun validEndpoint(url: HttpUrl): Boolean =
        url.isHttps && url.port == 443 && ManagedPublicAdapter.hostAllowed(url.host) &&
            url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
            url.toString().length <= 2_400

    internal fun request(url: HttpUrl, accept: String): Request {
        require(validEndpoint(url)) { "Invalid public source HTTPS endpoint" }
        return Request.Builder().url(url).get()
            .header("Accept", accept).header("User-Agent", UA).build()
    }

    fun imageUrl(url: HttpUrl): String = mediaUrl(url, "image")

    fun developmentImageUrl(url: HttpUrl, sourceId: String): String =
        developmentMediaUrl(url, sourceId).also {
            require(ManagedSourceCatalogRegistry.currentDevelopmentApproval(sourceId)?.allowsMedia(url) == true)
        }

    private fun developmentMediaUrl(url: HttpUrl, sourceId: String): String =
        endpoint.newBuilder().addPathSegment("image").addQueryParameter("target", url.toString())
            .addQueryParameter("developmentSource", sourceId).build().toString()

    fun bookUrl(url: HttpUrl, format: String): String {
        require(format in setOf("epub", "txt"))
        return mediaUrl(url, format)
    }

    private fun mediaUrl(url: HttpUrl, kind: String): String {
        require(validEndpoint(url))
        return endpoint.newBuilder().addPathSegment(kind)
            .addQueryParameter("target", url.toString()).build().toString()
    }

    fun isRoute(url: HttpUrl): Boolean = url.host == ROUTE_HOST

    private data class Media(val kind: String, val target: HttpUrl)

    private fun decodeRoute(url: HttpUrl): Media {
        val kind = url.pathSegments.getOrNull(1).orEmpty()
        val target = url.queryParameter("target")?.toHttpUrlOrNull()
        val developer = url.queryParameter("developmentSource")
        val canonical = if (target == null || !validEndpoint(target)) null else if (developer == null) mediaUrl(target, kind) else {
            if (kind != "image" || ManagedSourceCatalogRegistry.currentDevelopmentApproval(developer)?.allowsMedia(target) != true)
                throw IOException("Development media permission withdrawn or invalid")
            developmentMediaUrl(target, developer)
        }
        if (!isRoute(url) || !url.isHttps || url.port != 443 || url.pathSegments.size != 2 ||
            url.pathSegments.first() != "v1" || url.querySize != (if (developer == null) 1 else 2) ||
            kind !in setOf("image", "epub", "txt") || target == null ||
            !validEndpoint(target) || canonical != url.toString()) {
            throw IOException("Invalid public media route")
        }
        return Media(kind, target)
    }

    private fun requestFor(media: Media): Request = request(media.target, when (media.kind) {
        "image" -> "image/webp,image/png,image/jpeg,image/gif,image/avif"
        "epub" -> "application/epub+zip,application/zip,application/octet-stream"
        "txt" -> "text/plain,application/octet-stream"
        else -> error("Unexpected public media kind")
    })

    private fun checked(response: Response, media: Media, original: Request, cancelled: () -> Boolean): Response {
        try {
            if (response.request.url != media.target || response.code in 300..399)
                throw IOException("Public source did not return a direct media response")
            if (response.code != 200) {
                // Keep HTTP failure code, but do not return the third-party body or headers.
                response.close()
                return Response.Builder().request(original).protocol(response.protocol)
                    .code(response.code).message("Public media failed")
                    .body(emptyBody()).build()
            }
            val body = response.body ?: throw IOException("Empty public media response")
            // The original public AiManhua chapter embeds JPEGs served by this exact
            // companion host with the nonstandard images/jpeg response type. Scope the
            // compatibility fix to its known attachment path and actual JPEG signature.
            val contentType = if (media.kind == "image" && media.target.host == "dm.iqtao.cn" &&
                media.target.encodedPath.startsWith("/Images/attached/") &&
                (media.target.encodedPath.endsWith(".jpg", ignoreCase = true) ||
                    media.target.encodedPath.endsWith(".jpeg", ignoreCase = true)) &&
                body.contentType()?.essence() == "images/jpeg"
            ) {
                if (body.contentLength() > MAX_IMAGE) throw IOException("Public source response exceeds its size budget")
                val buffer = body.source()
                if (!buffer.request(3L) || (buffer.buffer[0L].toInt() and 0xff) != 255 ||
                    (buffer.buffer[1L].toInt() and 0xff) != 216 || (buffer.buffer[2L].toInt() and 0xff) != 255)
                    throw IOException("Expected an AiManhua JPEG signature")
                "image/jpeg".toMediaType()
            } else body.contentType()
            val essence = contentType?.essence()
            val size = when (media.kind) {
                "image" -> {
                    if (essence !in setOf("image/webp","image/png","image/jpeg","image/gif","image/avif"))
                        throw IOException("Expected a public raster image")
                    MAX_IMAGE
                }
                "epub" -> {
                    if (essence !in setOf("application/epub+zip","application/zip","application/octet-stream"))
                        throw IOException("Expected a public EPUB")
                    MAX_EBOOK
                }
                "txt" -> {
                    if (essence !in setOf("text/plain","application/octet-stream"))
                        throw IOException("Expected a public text ebook")
                    MAX_EBOOK
                }
                else -> error("Unexpected public media kind")
            }
            val result = Response.Builder().request(original).protocol(response.protocol).code(200).message("OK")
                .body(limit(body, size, contentType, cancelled))
            contentType?.let { result.header("Content-Type", it.toString()) }
            if (body.contentLength() >= 0) result.header("Content-Length", body.contentLength().toString())
            return result.build()
        } catch (e: Exception) {
            response.close()
            throw e
        }
    }

    private fun emptyBody() = object : ResponseBody() {
        override fun contentType(): MediaType? = null
        override fun contentLength() = 0L
        override fun source() = Buffer()
    }

    /** Generic covers and comic image render/download clients share this entry point. */
    val interceptor = imageInterceptor { client }

    internal fun imageInterceptor(secureClient: () -> OkHttpClient): Interceptor = Interceptor { chain ->
        val req = chain.request()
        if (!isRoute(req.url)) return@Interceptor chain.proceed(req)
        if (req.method != "GET" || chain.call().isCanceled()) throw IOException("Invalid public media request")
        val media = decodeRoute(req.url)
        // DownloadWorker enters ebook routes through the cancellable method below.
        if (media.kind != "image") throw IOException("Unexpected public image route")
        val secureCall = secureClient().newCall(requestFor(media))
        checked(secureCall.execute(), media, req) {
            chain.call().isCanceled().also { if (it) secureCall.cancel() }
        }
    }

    /** Ebook worker bypasses its general-purpose client, including any persisted headers or proxy. */
    suspend fun executeBook(original: Request, secureClient: OkHttpClient = client): Response {
        val media = decodeRoute(original.url)
        if (original.method != "GET" || media.kind !in setOf("epub", "txt"))
            throw IOException("Unexpected public ebook route")
        val secureCall = secureClient.newCall(requestFor(media))
        return checked(secureCall.executeCancellable(), media, original, secureCall::isCanceled)
    }

    internal fun limit(
        body: ResponseBody,
        maximum: Long,
        contentType: MediaType? = body.contentType(),
        cancelled: () -> Boolean = { false },
    ): ResponseBody {
        if (body.contentLength() > maximum) throw IOException("Public source response exceeds its size budget")
        val limited = object : ForwardingSource(body.source()) {
            var size = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (cancelled()) throw IOException("Public media request was cancelled")
                if (byteCount == 0L) return 0L
                if (size == maximum) {
                    val excess = Buffer()
                    if (super.read(excess, 1L) != -1L) throw IOException("Public source response exceeds its size budget")
                    return -1L
                }
                val read = super.read(sink, minOf(byteCount, maximum - size))
                if (read >= 0L) size += read
                return read
            }
        }.buffer()
        return object : ResponseBody() {
            override fun contentType() = contentType
            override fun contentLength() = body.contentLength()
            override fun source() = limited
        }
    }
}

private fun MediaType.essence() = "$type/$subtype"
