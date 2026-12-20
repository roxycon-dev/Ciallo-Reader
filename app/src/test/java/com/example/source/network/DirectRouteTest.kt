package com.example.source.network

import android.app.Application
import com.example.source.js.SourceDns
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DirectRouteTest {
    @After
    fun tearDown() {
        DirectRouteRegistry.resetToBuiltIn()
        GlobalNetworkPolicy.update(NetworkSettings())
    }

    @Test
    fun builtInDefaultsContainPixivAndCdndm5() {
        val pixiv = DirectRouteRegistry.match("  APP-API.PIXIV.NET. ")
        assertNotNull(pixiv)
        assertEquals("pixiv", pixiv!!.id)
        assertEquals(DirectRouteMode.REPLACE, pixiv.mode)
        assertTrue(pixiv.quicEnabled)
        assertTrue(pixiv.verifyCertificates)
        assertEquals(7, pixiv.hosts.size)
        assertEquals(
            listOf("104.18.10.118", "104.18.11.118", "104.18.42.239", "172.64.145.1"),
            pixiv.edgeAddresses.map { it.hostAddress },
        )

        val cdndm5 = DirectRouteRegistry.match("TEL.CDNDM5.COM.")
        assertNotNull(cdndm5)
        assertEquals("cdndm5", cdndm5!!.id)
        assertEquals(DirectRouteMode.FALLBACK, cdndm5.mode)
        assertFalse(cdndm5.quicEnabled)
        assertTrue(cdndm5.verifyCertificates)
        assertEquals(listOf("222.200.254.75"), cdndm5.edgeAddresses.map { it.hostAddress })

        assertNull(DirectRouteRegistry.match("evilcdndm5.com"))
        assertNull(DirectRouteRegistry.match("pixiv.net.evil.example"))
        assertNull(DirectRouteRegistry.match("example.com"))
    }

    @Test
    fun longestWildcardSuffixWins() {
        val json = """
            {
              "schema": "ciallo-direct-routes/v1",
              "revision": 5,
              "routes": [
                {
                  "id": "broad",
                  "hosts": ["*.example.com"],
                  "edgeIps": ["104.18.10.118"],
                  "mode": "fallback",
                  "quicEnabled": false,
                  "verifyCertificates": true
                },
                {
                  "id": "narrow",
                  "hosts": ["*.img.example.com"],
                  "edgeIps": ["172.64.145.1"],
                  "mode": "replace",
                  "quicEnabled": true,
                  "verifyCertificates": true
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        assertTrue(DirectRouteRegistry.installRemote(DirectRouteCodec.decode(json)))
        assertEquals("narrow", DirectRouteRegistry.match("a.img.example.com")?.id)
        assertEquals("broad", DirectRouteRegistry.match("api.example.com")?.id)
        assertNull(DirectRouteRegistry.match("notexample.com"))
    }

    @Test
    fun codecRejectsInsecureTlsPrivateIpsAndMalformedPatterns() {
        fun bad(payload: String) {
            assertThrows(IllegalArgumentException::class.java) {
                DirectRouteCodec.decode(payload.toByteArray(Charsets.UTF_8))
            }
        }
        // verifyCertificates = false
        bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[{"id":"r1","hosts":["a.example.com"],"edgeIps":["104.18.10.118"],"verifyCertificates":false}]}""")
        // Non-public IPs
        for (ip in listOf("127.0.0.1", "10.0.0.1", "192.168.1.1", "172.16.0.1", "100.64.0.1", "169.254.1.1", "0.0.0.0", "::1", "fc00::1", "::ffff:127.0.0.1")) {
            bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[{"id":"r1","hosts":["a.example.com"],"edgeIps":["$ip"],"verifyCertificates":true}]}""")
        }
        // Empty routes, invalid mode, bare wildcard
        bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[]}""")
        bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[{"id":"r1","hosts":["a.example.com"],"edgeIps":["104.18.10.118"],"mode":"compat"}]}""")
        bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[{"id":"r1","hosts":["*"],"edgeIps":["104.18.10.118"]}]}""")
        bad("""{"schema":"ciallo-direct-routes/v1","revision":1,"routes":[{"id":"r1","hosts":["a.*.example.com"],"edgeIps":["104.18.10.118"]}]}""")
    }

    @Test
    fun interceptorRespectsProxyModesNonTargetsPlainHttpAndFallback() {
        val fakeProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
        assertTrue(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.HTTP), null))
        assertTrue(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.SOCKS5), null))
        assertTrue(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.SYSTEM), fakeProxy))
        assertFalse(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.SYSTEM), null))
        assertFalse(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.SYSTEM), Proxy.NO_PROXY))
        assertFalse(DirectRouteInterceptor.shouldBypass(NetworkSettings(proxyMode = ProxyMode.DIRECT), fakeProxy))

        val cronetCalls = AtomicInteger(0)
        var settings = NetworkSettings(proxyMode = ProxyMode.DIRECT)
        var systemProxy: Proxy? = null
        var cronetFailure: IOException? = null

        val interceptor = DirectRouteInterceptor(
            settingsProvider = { settings },
            systemProxyProvider = { systemProxy },
            transportAvailable = { true },
            executor = { _, _, _, _, _, _ ->
                cronetCalls.incrementAndGet()
                cronetFailure?.let { throw it }
                DirectCronetTransport.Result(200, listOf("Content-Type" to "text/plain"), "cronet-ok".toByteArray(), "h3")
            },
        )

        // 1. DIRECT mode + Pixiv HTTPS -> Cronet used
        val directResp = interceptor.intercept(fakeChain("https://app-api.pixiv.net/v1/test"))
        assertEquals("cronet-ok", directResp.body?.string())
        assertEquals("h3", directResp.message)
        assertEquals(1, cronetCalls.get())

        // 2. SYSTEM mode with no active system proxy -> Cronet used
        settings = NetworkSettings(proxyMode = ProxyMode.SYSTEM)
        systemProxy = null
        val sysNoProxyResp = interceptor.intercept(fakeChain("https://i.pximg.net/test.jpg"))
        assertEquals("cronet-ok", sysNoProxyResp.body?.string())
        assertEquals(2, cronetCalls.get())

        // 3. SYSTEM mode WITH active system proxy -> bypasses Cronet
        systemProxy = fakeProxy
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("https://app-api.pixiv.net/v1/test")).body?.string())
        assertEquals(2, cronetCalls.get())

        // 4. Explicit HTTP / SOCKS5 proxy -> bypasses Cronet
        systemProxy = null
        settings = NetworkSettings(proxyMode = ProxyMode.HTTP)
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("https://app-api.pixiv.net/v1/test")).body?.string())
        settings = NetworkSettings(proxyMode = ProxyMode.SOCKS5)
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("https://app-api.pixiv.net/v1/test")).body?.string())
        assertEquals(2, cronetCalls.get())

        // 5. Non-target host, plaintext HTTP, and DNS-only fallback route -> bypass Cronet
        settings = NetworkSettings(proxyMode = ProxyMode.DIRECT)
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("https://example.com/a")).body?.string())
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("http://app-api.pixiv.net/a")).body?.string())
        assertEquals("okhttp-ok", interceptor.intercept(fakeChain("https://tel.cdndm5.com/1.jpg")).body?.string())
        assertEquals(2, cronetCalls.get())

        // 6. Cronet failure -> falls back cleanly to OkHttp
        cronetFailure = IOException("quic handshake timeout")
        val fallbackResp = interceptor.intercept(fakeChain("https://app-api.pixiv.net/v1/test"))
        assertEquals("okhttp-ok", fallbackResp.body?.string())
        assertEquals(3, cronetCalls.get())
    }

    @Test
    fun sourceDnsFallbackDeduplicatesByContentAndHandlesSystemFailure() {
        val sameAsPinned = InetAddress.getByAddress(byteArrayOf(222.toByte(), 200.toByte(), 254.toByte(), 75.toByte()))
        val primary = InetAddress.getByAddress(byteArrayOf(1.toByte(), 1.toByte(), 1.toByte(), 1.toByte()))
        val dnsWithSystem = SourceDns.dns(object : Dns {
            override fun lookup(hostname: String) = listOf(primary, sameAsPinned)
        })
        val merged = dnsWithSystem.lookup("tel.cdndm5.com")
        assertEquals(listOf("1.1.1.1", "222.200.254.75"), merged.map { it.hostAddress })

        // When system DNS throws, fallback edge IP is still returned.
        SourceDns.clearCaches()
        val failingBase = SourceDns.dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw UnknownHostException(hostname)
        })
        assertEquals(listOf("222.200.254.75"), failingBase.lookup("img.cdndm5.com").map { it.hostAddress })
    }

    @Test
    fun hotUpdateRejectsDowngradeAndInvalidatesDnsCaches() {
        var invalidations = 0
        DirectRouteRegistry.addInvalidationListener { invalidations++ }

        val rev2 = DirectRouteCodec.decode(
            """
                {
                  "schema": "ciallo-direct-routes/v1",
                  "revision": 2,
                  "routes": [
                    {
                      "id": "demo",
                      "hosts": ["demo.example.org"],
                      "edgeIps": ["104.18.42.239"],
                      "mode": "replace",
                      "quicEnabled": false,
                      "verifyCertificates": true
                    }
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8),
        )
        assertTrue(DirectRouteRegistry.installRemote(rev2))
        assertTrue(invalidations >= 1)
        assertEquals(listOf("104.18.42.239"), NetworkDns.dns(NetworkSettings()).lookup("demo.example.org").map { it.hostAddress })

        val rev1 = DirectRouteCodec.decode(
            """
                {
                  "schema": "ciallo-direct-routes/v1",
                  "revision": 1,
                  "routes": [
                    {
                      "id": "demo",
                      "hosts": ["demo.example.org"],
                      "edgeIps": ["104.18.10.118"],
                      "mode": "replace",
                      "quicEnabled": false,
                      "verifyCertificates": true
                    }
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8),
        )
        assertFalse(DirectRouteRegistry.installRemote(rev1))
        assertEquals("104.18.42.239", DirectRouteRegistry.match("demo.example.org")?.edgeIps?.first())

        DirectRouteRegistry.resetToBuiltIn()
        assertEquals("pixiv", DirectRouteRegistry.match("app-api.pixiv.net")?.id)
        assertNull(DirectRouteRegistry.match("demo.example.org"))
    }

    private fun fakeChain(url: String): Interceptor.Chain {
        val req = Request.Builder().url(url).build()
        return object : Interceptor.Chain {
            override fun request(): Request = req
            override fun proceed(request: Request): Response = Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("okhttp-ok".toResponseBody())
                .build()
            override fun connection(): Connection? = null
            override fun call(): Call = object : Call {
                override fun request(): Request = req
                override fun execute(): Response = error("unused")
                override fun enqueue(responseCallback: okhttp3.Callback) = error("unused")
                override fun cancel() = Unit
                override fun isExecuted(): Boolean = false
                override fun isCanceled(): Boolean = false
                override fun timeout() = okio.Timeout.NONE
                override fun clone(): Call = this
            }
            override fun connectTimeoutMillis(): Int = 5000
            override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 5000
            override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 5000
            override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        }
    }
}
