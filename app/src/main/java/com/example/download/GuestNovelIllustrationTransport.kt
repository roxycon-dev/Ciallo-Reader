package com.example.download

import com.example.data.readImportBytes
import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.executeCancellable
import com.example.source.sync.ManagedPublicTransfer
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException

/** Keep protected catalog media out of a novel source's ordinary HTTP client. */
internal class GuestNovelIllustrationTransport(
    private val legacy: OkHttpClient,
    private val protectedClient: OkHttpClient = routeOnlyClient,
) {
    private val noRefererClient by lazy { legacy.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .cookieJar(CookieJar.NO_COOKIES)
        .build() }

    /** A repository chapter key is not a website address. Do not send it in a header. */
    suspend fun readWithoutReferer(imageUrl: String): ByteArray = read(null, imageUrl)

    suspend fun read(chapterId: String?, imageUrl: String): ByteArray {
        val image = imageUrl.toHttpUrl()
        require(image.username.isEmpty() && image.password.isEmpty()) { tr("插图地址异常") }
        val routed = ManagedPublicTransfer.isRoute(image)
        val noReferer = chapterId == null && !routed
        if (noReferer) require(image.isHttps && image.port == 443) { tr("插图地址异常") }
        val request = Request.Builder().url(image).get().apply {
            if (!routed) {
                if (chapterId != null) header("Referer", chapterId)
                header("User-Agent", "Mozilla/5.0")
            }
        }.build()
        val client = if (routed) protectedClient else if (noReferer) noRefererClient else legacy
        return client.newCall(request).executeCancellable().use { response ->
            if (!response.isSuccessful) throw SourceException.NetworkError("插图下载失败（HTTP " + response.code + "）")
            val body = response.body ?: error("插图为空")
            if (routed || noReferer) {
                val type = body.contentType()?.let { it.type + "/" + it.subtype }
                require(type in imageMimes) { "Expected a protected raster image" }
                require(body.contentLength() <= MAX_BYTES) { "Guest novel illustration exceeds the 16 MiB budget" }
            }
            body.byteStream().use { it.readImportBytes(MAX_BYTES) }
        }
    }

    internal companion object {
        private const val MAX_BYTES = 16 * 1024 * 1024
        private val imageMimes = setOf("image/webp", "image/jpeg", "image/png", "image/gif", "image/avif")
        // This outer client may never perform DNS or send a request. The existing
        // media interceptor decodes the token and uses its own protected HTTPS client.
        private val routeOnlyClient by lazy { OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .cookieJar(CookieJar.NO_COOKIES)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    throw UnknownHostException("Protected EPUB artwork requires internal routing")
            })
            .addInterceptor(ManagedPublicTransfer.interceptor)
            .build() }
    }
}
