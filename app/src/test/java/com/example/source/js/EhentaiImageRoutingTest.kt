package com.example.source.js

import com.example.source.network.DirectRouteInterceptor
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

class EhentaiImageRoutingTest {
    @Test fun noSniIsLimitedToExactThumbnailHosts() {
        assertTrue(EhentaiThumbnailTls.isNoSniHost("EHGT.org."))
        assertTrue(EhentaiThumbnailTls.isNoSniHost("www.EHGT.org"))
        for (host in listOf("ehgt.org.example", "evil-ehgt.org", "a.ehgt.org", "e-hentai.org", "hath.network")) {
            assertFalse(host, EhentaiThumbnailTls.isNoSniHost(host))
        }
    }

    @Test fun thumbnailClientClearsSniAndKeepsOkHttpVerification() {
        val base = OkHttpClient.Builder().addInterceptor(DirectRouteInterceptor).build()
        val client = EhentaiThumbnailTls.directClient(base)
        assertSame(base.hostnameVerifier, client.hostnameVerifier)
        assertEquals(Proxy.NO_PROXY, client.proxy)
        assertFalse(client.followRedirects)
        assertFalse(DirectRouteInterceptor in client.interceptors)
        assertTrue(client.connectionSpecs.all { it.isTls && !it.supportsTlsExtensions })
        val loopback = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use { tcp ->
                server.accept().use {
                    val socket = client.sslSocketFactory.createSocket(tcp, "ehgt.org", server.localPort, true)
                    (socket as SSLSocket).use {
                        assertTrue(it.sslParameters.serverNames.isNullOrEmpty())
                    }
                }
            }
        }
    }

    @Test fun okHttpDoesNotRestoreThumbnailHostnameInClientHello() {
        val loopback = InetAddress.getLoopbackAddress()
        val client = EhentaiThumbnailTls.directClient(OkHttpClient()).newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String) = listOf(loopback)
            })
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
        ServerSocket(0, 1, loopback).use { server ->
            val hello = CompletableFuture.supplyAsync {
                server.accept().use { peer ->
                    peer.soTimeout = 5000
                    val input = DataInputStream(peer.getInputStream())
                    assertEquals(22, input.readUnsignedByte()) // TLS handshake record
                    input.readUnsignedShort() // record version
                    ByteArray(input.readUnsignedShort()).also(input::readFully)
                }
            }
            val request = Request.Builder().url("https://www.ehgt.org:${server.localPort}/a.jpg").build()
            // The listener closes after the first record, before any certificate is sent.
            assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
            val bytes = hello.get(5, TimeUnit.SECONDS)
            assertEquals(1, bytes.first().toInt()) // ClientHello
            assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("ehgt.org"))
        }
    }

    @Test fun routesOnlyTheActualHathHttpsHost() {
        assertTrue(isEhentaiHathImageUrl("https://hath.network/example.png"))
        assertTrue(isEhentaiHathImageUrl("https://cdn.HATH.network:443/example.png"))
        assertTrue(isEhentaiHathImageUrl("https://cdn.hath.network./example.png"))
    }

    @Test fun keepsLookalikesAndUnusableAuthorityOutOfDedicatedTransport() {
        for (url in listOf(
            "https://hath.network.example.invalid/example.png",
            "https://nothath.network/example.png",
            "https://example.invalid/hath.network/example.png",
            "https://example.invalid/picture?target=hath.network",
            "https://hath.network@example.invalid/example.png",
            "https://user:secret@cdn.hath.network/example.png",
            "http://cdn.hath.network/example.png",
            "//cdn.hath.network/example.png",
            "not a URL"
        )) {
            assertFalse(url, isEhentaiHathImageUrl(url))
        }
    }
}
