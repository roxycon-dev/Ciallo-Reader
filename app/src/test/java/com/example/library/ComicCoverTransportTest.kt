package com.example.library

import android.app.Application
import com.example.source.js.EhentaiThumbnailTls
import com.example.source.js.ImportedComicSources
import com.example.source.network.DirectRouteInterceptor
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.NetworkSettings
import com.example.source.network.ProxyMode
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComicCoverTransportTest {
    @After fun resetPolicy() = GlobalNetworkPolicy.update(NetworkSettings())

    @Test fun removesRestrictedHeadersCaseInsensitively() {
        val request = Request.Builder().url("https://img.picacomic.com/cover.jpg")
            .header("Referer", "https://picacomic.com/").header("Accept", "image/*")
        for (name in listOf("Connection", "keep-alive", "PROXY-Connection", "Transfer-Encoding",
            "accept-encoding", "Host", "content-length", "Upgrade", "TE")) {
            request.addHeader(name, "unused")
        }
        val cleaned = GenericCoverLoader.coverRequestBuilder(request.build()).build()
        assertEquals(setOf("Referer", "Accept"), cleaned.headers.names())
    }

    @Test fun jmFallbackPreservesEncodedAlbumPathAndQueryAndCannotLoop() {
        val url = "https://cdn-msp12.jmdanjonproxy.xyz/media/albums/ab%2Fcd.jpg?v=x%2By".toHttpUrl()
        val fallback = requireNotNull(GenericCoverLoader.jmFallbackUrl(url))
        assertEquals("https://cdn-msp.jmapinodeudzn.net/media/albums/ab%2Fcd.jpg?v=x%2By", fallback.toString())
        assertNull(GenericCoverLoader.jmFallbackUrl(fallback))
        assertNull(GenericCoverLoader.jmFallbackUrl(fallback.newBuilder().host("${fallback.host}.").build()))
        assertNull(GenericCoverLoader.jmFallbackUrl(url.newBuilder().host("img.picacomic.com").build()))
        assertNull(GenericCoverLoader.jmFallbackUrl(url.newBuilder().encodedPath("/media/photos/page.jpg").build()))
        assertNull(GenericCoverLoader.jmFallbackUrl(url.newBuilder().encodedPath("/media/albums/").build()))
    }

    @Test fun jmRetriesOnceOnNetworkErrorsAndUnsuccessfulResponses() {
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))
        val base = GenericCoverLoader.client(RuntimeEnvironment.getApplication())
        val request = Request.Builder().url("https://cdn-msp3.jmapiproxy3.cc/media/albums/123.jpg").build()
        for (firstCode in listOf(null, 404, 503)) {
            val hosts = mutableListOf<String>()
            val client = base.newBuilder().apply { interceptors().remove(DirectRouteInterceptor) }
                .addInterceptor { chain ->
                    hosts += chain.request().url.host
                    val code = if (hosts.size == 1) firstCode ?: throw IOException("reset") else 502
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(code).message("test").body("".toResponseBody()).build()
                }.build()
            client.newCall(request).execute().use { assertEquals(502, it.code) }
            assertEquals(listOf(request.url.host, "cdn-msp.jmapinodeudzn.net"), hosts)
        }
    }

    @Test fun noSniRequiresDirectHttpsGetAndPreservesImportedSourceRestrictions() {
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))
        val request = Request.Builder().url("https://ehgt.org/a.jpg").build()
        assertTrue(EhentaiThumbnailTls.shouldUse(request))
        assertTrue(EhentaiThumbnailTls.shouldUse(request.newBuilder().url("https://www.ehgt.org/a").build()))
        assertFalse(EhentaiThumbnailTls.shouldUse(request.newBuilder().head().build()))
        assertFalse(EhentaiThumbnailTls.shouldUse(request.newBuilder().url("http://ehgt.org/a").build()))
        assertFalse(EhentaiThumbnailTls.shouldUse(request.newBuilder().url("https://ehgt.org.example/a").build()))
        assertFalse(EhentaiThumbnailTls.shouldUse(request.newBuilder()
            .header(ImportedComicSources.MEDIA_SCOPE_HEADER, "test").build()))
        for (mode in listOf(ProxyMode.HTTP, ProxyMode.SOCKS5)) {
            GlobalNetworkPolicy.update(NetworkSettings(proxyMode = mode))
            assertFalse(EhentaiThumbnailTls.shouldUse(request))
        }
    }
}
