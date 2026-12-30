package com.example.source.network

import android.app.Application
import com.example.source.ensureDirectRouteLast
import com.example.source.js.SourceDns
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    @Test
    fun builtInContainsVerifiedComicRoutesAndExcludesBrokenEdgeHosts() {
        val expectedQuic = mapOf(
            "picaapi.picacomic.com" to "picacg",
            "manhuabika.com" to "picacg",
            "s3.picacomic.com" to "picacg",
            "img.picacomic.com" to "picacg",
            "storage-next.picacomic.com" to "picacg",
            "e-hentai.org" to "ehentai",
            "exhentai.org" to "ehentai",
            "nhentai.net" to "nhentai",
            "i3.nhentai.net" to "nhentai",
            "t3.nhentai.net" to "nhentai",
            "www.mxshm.top" to "mxs",
            "www.jjmhw13.one" to "mxs",
            "comick.art" to "comick",
            "cdn1.comicknew.pictures" to "comick",
            "h-comic.link" to "hcomic",
            "www.19manhua.com" to "nineteen",
            "p4p.18rouman.vip" to "nineteen",
            "p6.18rouman.vip" to "nineteen",
            "mycomic.com" to "mycomic",
            "biccam.com" to "mycomic",
            "www.pufeimanhua.com" to "pufei",
            "api.copy202601.com" to "copy_manga",
            "www.wnacg.com" to "wnacg",
            "t4.qy0.ru" to "wnacg",
            "img5.qy0.ru" to "wnacg",
            "www.manwacs.cc" to "manwaba",
            "tu.mhttu.cc" to "manwaba",
            "mapi.hotmangasd.com" to "hot_manga",
            "baozimh.org" to "goda",
            "m.hipmh.com" to "xipi",
            "www.bilimanga.net" to "bilimanga",
            "cdn-msp.jmapinodeudzn.net" to "jm",
            "cdn-msp2.jmapiproxy1.cc" to "jm",
            "cdn-msp.jmapiproxy2.cc" to "jm",
            "cdn-msp.jmapiproxy3.cc" to "jm",
            "cdn-msp3.jmapiproxy3.cc" to "jm",
            "cdn-msp12.jmdanjonproxy.xyz" to "jm",
            "i2.nhentai.net" to "nhentai",
            "t7.nhentai.net" to "nhentai",
        )
        for ((host, id) in expectedQuic) {
            val route = DirectRouteRegistry.match(host)
            assertNotNull("Expected route for $host", route)
            assertEquals(id, route!!.id)
            assertEquals(DirectRouteMode.REPLACE, route.mode)
            assertTrue(route.quicEnabled)
            assertTrue(route.verifyCertificates)
        }
        val ehApi = DirectRouteRegistry.match("api.e-hentai.org")
        assertNotNull(ehApi)
        assertEquals("ehentai_api", ehApi!!.id)
        assertEquals(DirectRouteMode.FALLBACK, ehApi.mode)
        assertFalse(ehApi.quicEnabled)

        assertTrue("img.picacomic.com" in DirectRouteRegistry.match("img.picacomic.com")!!.quicHints)
        for (domain in listOf(
            "jmapinodeudzn.net", "jmapiproxy1.cc", "jmapiproxy2.cc", "jmapiproxy3.cc",
            "jmapiproxy4.cc", "jmapiproxy.cc", "jmdanjonproxy.xyz", "jm18c-twie.club", "jm18c-tsh.club",
        )) {
            assertEquals("jm", DirectRouteRegistry.match("cdn-msp99.$domain")?.id)
        }
        for (route in DirectRouteRegistry.BUILT_IN.routes.filter { it.id in setOf("jm", "picacg") }) {
            assertEquals(route.hosts.filterNot { it.startsWith("*.") }, route.quicHints)
        }

        // Broken or cross-zone-403 hosts must stay excluded.
        assertNull(DirectRouteRegistry.match("h-comic.com"))
        assertNull(DirectRouteRegistry.match("api.h-comic.com"))
        assertNull(DirectRouteRegistry.match("sd.mangafunb.fun"))
        assertNull(DirectRouteRegistry.match("i1.nhentai.net"))
        assertNull(DirectRouteRegistry.match("t1.nhentai.net"))
        assertNull(DirectRouteRegistry.match("p3p.18rouman.vip"))
    }

    @Test
    fun ehgtUsesVerifiedDnsFallbackOnly() {
        val ips = listOf("185.132.132.76", "185.132.132.79", "62.112.8.152")
        val dns = SourceDns.dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw UnknownHostException(hostname)
        })
        for (host in listOf("ehgt.org", "www.ehgt.org")) {
            val route = requireNotNull(DirectRouteRegistry.match(host))
            assertEquals("ehgt", route.id)
            assertEquals(DirectRouteMode.FALLBACK, route.mode)
            assertFalse(route.quicEnabled)
            assertTrue(route.quicHints.isEmpty())
            assertTrue(route.verifyCertificates)
            assertEquals(ips, dns.lookup(host).map { it.hostAddress })
        }
        assertNull(DirectRouteRegistry.match("other.ehgt.org"))
    }

    @Test
    fun ensureDirectRouteLastKeepsDirectInterceptorAfterCustomInterceptors() {
        val custom = Interceptor { chain -> chain.proceed(chain.request()) }
        val built = com.example.source.SharedHttpTransport.builder()
            .addInterceptor(custom)
            .ensureDirectRouteLast()
            .build()
        val directIndices = built.interceptors.mapIndexedNotNull { idx, it ->
            if (it === DirectRouteInterceptor || it is DirectRouteInterceptor) idx else null
        }
        assertEquals(listOf(built.interceptors.lastIndex), directIndices)
        assertTrue(built.interceptors.indexOf(custom) < directIndices.single())
    }

    @Test
    fun coverHelpersHandleProtocolRelativeEncryptedPathsAndHitomiWebp() {
        assertEquals("https://t4.qy0.ru/a.webp", com.example.source.normalizeCoverUrl("//t4.qy0.ru/a.webp"))
        assertEquals("", com.example.source.normalizeCoverUrl("   "))

        assertTrue(com.example.library.MhttuImageDecryptor.isEncryptedUrl("tu.mhttu.cc", "/a/1.jpg"))
        assertTrue(com.example.library.MhttuImageDecryptor.isEncryptedUrl("52.128.238.250", "/en_images/20255/cover/59836.jpg"))
        assertFalse(com.example.library.MhttuImageDecryptor.isEncryptedUrl("example.com", "/covers/1.jpg"))

        // Round-trip AES-256-CBC decryption for /en_images/ cover bytes.
        val key = "0B6666A0-BB59-1381-B746-a0E4C9AC".toByteArray(Charsets.UTF_8).copyOf(32)
        val iv = ByteArray(16) { (it + 1).toByte() }
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.IvParameterSpec(iv),
        )
        val encrypted = iv + cipher.doFinal(fakeJpeg)
        val decrypted = com.example.library.MhttuImageDecryptor.decryptIfNeeded(encrypted)
        assertTrue(fakeJpeg.contentEquals(decrypted))

        val hitomiVariants = com.example.library.ImageBytes.webpVariants(
            "https://atn.gold-usergeneratedcontent.net/avifbigtn/a/d5/deadbeef.webp",
        )
        assertEquals(
            "https://tn.gold-usergeneratedcontent.net/webpbigtn/a/d5/deadbeef.webp",
            hitomiVariants.firstOrNull(),
        )

        val md = com.example.source.impl.MangaDexSource()
        val officialCover = md.peekCoverRequest("https://uploads.mangadex.org/covers/id/file.jpg.512.jpg")
        assertNotNull(officialCover)
        assertTrue(officialCover!!.headers["User-Agent"].orEmpty().startsWith("Ciallo-Reader/"))
        assertFalse(officialCover.headers.containsKey("Referer"))
    }

    @Test
    fun interceptorPreservesPostContentTypeAndRedirectFinalUrl() {
        var capturedHeaders: List<Pair<String, String>> = emptyList()
        val interceptor = DirectRouteInterceptor(
            settingsProvider = { NetworkSettings(proxyMode = ProxyMode.DIRECT) },
            systemProxyProvider = { null },
            transportAvailable = { true },
            executor = { _, _, _, headers, _, _ ->
                capturedHeaders = headers
                DirectCronetTransport.Result(
                    status = 200,
                    headers = listOf("Content-Type" to "application/json"),
                    body = """{"ok":true}""".toByteArray(Charsets.UTF_8),
                    protocol = "h3",
                    finalUrl = "https://manhuabika.com/final",
                )
            },
        )
        val req = Request.Builder()
            .url("https://picaapi.picacomic.com/auth/sign-in")
            .post("""{}""".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val resp = interceptor.intercept(fakeChainWithRequest(req))
        assertEquals(200, resp.code)
        assertTrue(capturedHeaders.any { it.first.equals("Content-Type", true) && it.second.contains("application/json") })
        assertEquals("https://manhuabika.com/final", resp.request.url.toString())
    }

    @Test
    fun cronetHeaderFilterStripsHopByHopHeadersAndBuiltInRoutesCoverBiliAndMyComicMedia() {
        for (blocked in listOf("Connection", "connection", "Keep-Alive", "Proxy-Connection", "Transfer-Encoding", "Upgrade", "TE", "Accept-Encoding", "Content-Length", "Host")) {
            assertTrue(blocked, DirectCronetTransport.isHopByHopOrRestrictedHeader(blocked))
        }
        for (allowed in listOf("User-Agent", "Referer", "Cookie", "Accept", "Accept-Language", "Sec-Fetch-Dest")) {
            assertFalse(allowed, DirectCronetTransport.isHopByHopOrRestrictedHeader(allowed))
        }
        assertEquals("bilimanga", DirectRouteRegistry.match("www.bilimanga.net")?.id)
        assertEquals("bilimanga", DirectRouteRegistry.match("i.motiezw.com")?.id)
        assertEquals("bilimanga", DirectRouteRegistry.match("w.motiezw.com")?.id)
        assertEquals("bilimanga", DirectRouteRegistry.match("cdn2.motiezw.com")?.id)
        assertEquals("mycomic", DirectRouteRegistry.match("mycomic.com")?.id)
        assertEquals("mycomic", DirectRouteRegistry.match("www.mycomic.com")?.id)
        assertEquals("mycomic", DirectRouteRegistry.match("biccam.com")?.id)
        assertEquals("mycomic", DirectRouteRegistry.match("cdn.biccam.com")?.id)
    }

    private fun fakeChainWithRequest(req: Request): Interceptor.Chain = object : Interceptor.Chain {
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

    private fun fakeChain(url: String): Interceptor.Chain = fakeChainWithRequest(Request.Builder().url(url).build())
}
