package com.example.source.network

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.ProxyInfo
import androidx.test.core.app.ApplicationProvider
import com.example.source.SharedHttpTransport
import com.example.source.js.JsSourceProxy
import com.example.source.js.SourceDns
import com.example.source.zlibrary.network.SystemProxyResolver
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [GlobalNetworkPolicyDynamicTest.ProxyConnectivityShadow::class])
class GlobalNetworkPolicyDynamicTest {

    @Implements(ConnectivityManager::class)
    class ProxyConnectivityShadow : ShadowConnectivityManager() {
        companion object {
            var systemProxy: ProxyInfo? = null
        }

        @Implementation
        fun getDefaultProxy(): ProxyInfo? = systemProxy
    }

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ProxyConnectivityShadow.systemProxy = null
        GlobalNetworkPolicy.initialize(context, NetworkSettingsStore.get(context))
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))
    }

    @After
    fun tearDown() {
        ProxyConnectivityShadow.systemProxy = null
        GlobalNetworkPolicy.update(NetworkSettings())
        DirectRouteRegistry.resetToBuiltIn()
    }

    @Test
    fun sharedTransportClientFollowsSystemProxyRemovalWithoutRebuild() {
        val target = URI("https://www.ihuaben.com/")
        ProxyConnectivityShadow.systemProxy = ProxyInfo.buildDirectProxy("127.0.0.1", 7890)
        val client = SharedHttpTransport.builder().build()

        assertNull("OkHttpClient must not pin a static proxy", client.proxy)
        val initialProxies = client.proxySelector.select(target)
        assertEquals(
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890)), Proxy.NO_PROXY),
            initialProxies,
        )

        // Simulate VPN / system proxy turning off after the client was already built.
        ProxyConnectivityShadow.systemProxy = null
        val epochBefore = GlobalNetworkPolicy.networkEpoch()
        GlobalNetworkPolicy.onNetworkChanged()

        assertTrue(GlobalNetworkPolicy.networkEpoch() > epochBefore)
        val afterProxies = client.proxySelector.select(target)
        assertEquals(listOf(Proxy.NO_PROXY), afterProxies)
    }

    @Test
    fun deadSystemProxyMarksProxyUnavailableAndUnlocksDirectRoute() {
        val target = URI("https://www.ihuaben.com/")
        val proxyAddr = InetSocketAddress("127.0.0.1", 7890)
        ProxyConnectivityShadow.systemProxy = ProxyInfo.buildDirectProxy("127.0.0.1", 7890)
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))
        val client = SharedHttpTransport.builder().build()

        assertTrue(DirectRouteInterceptor.shouldBypass())
        assertEquals(
            listOf(Proxy(Proxy.Type.HTTP, proxyAddr), Proxy.NO_PROXY),
            client.proxySelector.select(target),
        )

        // Simulate stale system HTTP proxy refusing connections after VPN turned off.
        client.proxySelector.connectFailed(target, proxyAddr, IOException("ECONNREFUSED"))

        assertNull(GlobalNetworkPolicy.activeSystemProxy())
        assertFalse(DirectRouteInterceptor.shouldBypass())
        assertEquals(listOf(Proxy.NO_PROXY), client.proxySelector.select(target))

        // Explicit network change clears dead-proxy cooldown so re-enabling VPN picks up proxy again.
        GlobalNetworkPolicy.onNetworkChanged()
        assertNotNull(GlobalNetworkPolicy.activeSystemProxy())
        assertTrue(DirectRouteInterceptor.shouldBypass())
        assertEquals(
            listOf(Proxy(Proxy.Type.HTTP, proxyAddr), Proxy.NO_PROXY),
            client.proxySelector.select(target),
        )
    }

    @Test
    fun sharedTransportClientFollowsProxyModeAndAuthUpdatesDynamically() {
        val target = URI("https://www.ihuaben.com/")
        val client = SharedHttpTransport.builder().build()
        val challengeResponse = Response.Builder()
            .request(Request.Builder().url("https://www.ihuaben.com/").build())
            .protocol(Protocol.HTTP_1_1)
            .code(407)
            .message("Proxy Authentication Required")
            .header("Proxy-Authenticate", "Basic realm=\"proxy\"")
            .body("".toResponseBody())
            .build()

        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))
        assertEquals(listOf(Proxy.NO_PROXY), client.proxySelector.select(target))
        assertNull(client.proxyAuthenticator.authenticate(null, challengeResponse))

        GlobalNetworkPolicy.update(
            NetworkSettings(
                proxyMode = ProxyMode.HTTP,
                proxyHost = "127.0.0.1",
                proxyPort = 8080,
                proxyUsername = "user",
                proxyPassword = "secret",
            ),
        )
        assertEquals(
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 8080))),
            client.proxySelector.select(target),
        )
        val authedRequest = client.proxyAuthenticator.authenticate(null, challengeResponse)
        assertNotNull(authedRequest)
        assertTrue(authedRequest!!.header("Proxy-Authorization")!!.startsWith("Basic "))

        // Do not loop infinitely if proxy keeps returning 407 after header was sent.
        val repeatedChallenge = challengeResponse.newBuilder().request(authedRequest).build()
        assertNull(client.proxyAuthenticator.authenticate(null, repeatedChallenge))

        GlobalNetworkPolicy.update(
            NetworkSettings(
                proxyMode = ProxyMode.SOCKS5,
                proxyHost = "127.0.0.1",
                proxyPort = 1080,
            ),
        )
        assertEquals(
            listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 1080))),
            client.proxySelector.select(target),
        )

        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))
        assertEquals(listOf(Proxy.NO_PROXY), client.proxySelector.select(target))
        assertNull(client.proxyAuthenticator.authenticate(null, challengeResponse))
    }

    @Test
    fun systemProxyResolverIgnoresStaleDefaultProxySelectorWhenConnectivityManagerReportsNone() {
        val original = ProxySelector.getDefault()
        try {
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> =
                    listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9999)))

                override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
            })
            ProxyConnectivityShadow.systemProxy = null
            assertNull(SystemProxyResolver.resolveSystem(context))
        } finally {
            ProxySelector.setDefault(original)
        }
    }

    @Test
    fun dohProviderAliUsesResolveEndpointAndNetworkDnsFallsBackToSystemOnEmptyOrError() {
        assertEquals("https://dns.alidns.com/resolve", DohProvider.ALI.url)

        val systemAddr = InetAddress.getByAddress("example.org", byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))
        val dohAddr = InetAddress.getByAddress("example.org", byteArrayOf(1, 2, 3, 4))
        val fakeSystemDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(systemAddr)
        }

        // Empty DoH answer must fall back to system DNS instead of throwing UnknownHostException.
        val emptyDohDns = NetworkDns.dns(
            settingsProvider = { NetworkSettings(dohEnabled = true, dohProvider = DohProvider.ALI, preferIpv4 = true) },
            dohQuery = { _, _ -> emptyList() },
            systemDns = fakeSystemDns,
        )
        assertEquals(listOf("93.184.216.34"), emptyDohDns.lookup("example.org").map { it.hostAddress })

        // Throwing DoH query must fall back to system DNS.
        NetworkDns.clearCaches()
        val failingDohDns = NetworkDns.dns(
            settingsProvider = { NetworkSettings(dohEnabled = true, dohProvider = DohProvider.CLOUDFLARE, preferIpv4 = true) },
            dohQuery = { _, _ -> throw IOException("connection reset") },
            systemDns = fakeSystemDns,
        )
        assertEquals(listOf("93.184.216.34"), failingDohDns.lookup("example.org").map { it.hostAddress })

        // Working DoH query is used and switches dynamically when dohEnabled changes.
        NetworkDns.clearCaches()
        val dynamicDns = NetworkDns.dns(
            settingsProvider = { GlobalNetworkPolicy.settings() },
            dohQuery = { _, _ -> listOf(dohAddr) },
            systemDns = fakeSystemDns,
        )
        GlobalNetworkPolicy.update(NetworkSettings(dohEnabled = false))
        assertEquals(listOf("93.184.216.34"), dynamicDns.lookup("example.org").map { it.hostAddress })

        GlobalNetworkPolicy.update(NetworkSettings(dohEnabled = true, dohProvider = DohProvider.DNSPOD))
        assertEquals(listOf("1.2.3.4"), dynamicDns.lookup("example.org").map { it.hostAddress })

        // SourceDns honors dynamic NetworkSettings as well.
        val sourceDns = SourceDns.dns(dynamicDns)
        GlobalNetworkPolicy.update(NetworkSettings(dohEnabled = false))
        assertEquals(listOf("93.184.216.34"), sourceDns.lookup("example.org").map { it.hostAddress })

        // Verify MockWebServer HTTP 400 response is also safely handled (queryDoh returns emptyList, no crash).
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("no 'dns' query parameter found"))
            server.start()
            val errorDns = NetworkDns.dns(
                settingsProvider = { NetworkSettings(dohEnabled = true, preferIpv4 = true) },
                dohQuery = { _, _ ->
                    val resp = okhttp3.OkHttpClient().newCall(Request.Builder().url(server.url("/dns-query")).build()).execute()
                    resp.use { if (!it.isSuccessful) emptyList() else listOf(dohAddr) }
                },
                systemDns = fakeSystemDns,
            )
            NetworkDns.clearCaches()
            assertEquals(listOf("93.184.216.34"), errorDns.lookup("example.org").map { it.hostAddress })
        }
    }

    @Test
    fun jsSourceProxyDoesNotTreatNoProxyAsActiveProxyAndClearsOnNetworkChange() {
        ProxyConnectivityShadow.systemProxy = ProxyInfo.buildDirectProxy("127.0.0.1", 7890)
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))
        assertTrue(JsSourceProxy.matches(context, "https://picaapi.picacomic.com/categories"))
        assertNotNull(GlobalNetworkPolicy.activeProxy(context))

        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT))
        assertFalse(JsSourceProxy.matches(context, "https://example.com/"))
        assertFalse(JsSourceProxy.matches(context, "https://picaapi.picacomic.com/categories"))
        assertNull(GlobalNetworkPolicy.activeProxy(context))

        // After switching back to SYSTEM with no proxy, proxy cache is empty and returns NO_PROXY.
        ProxyConnectivityShadow.systemProxy = null
        val epochBefore = GlobalNetworkPolicy.networkEpoch()
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))
        assertTrue(GlobalNetworkPolicy.networkEpoch() > epochBefore)
        assertFalse(JsSourceProxy.matches(context, "https://picaapi.picacomic.com/categories"))
        assertNull(GlobalNetworkPolicy.activeProxy(context))
        assertEquals(listOf(Proxy.NO_PROXY), JsSourceProxy.selector(context).select(URI("https://picaapi.picacomic.com/")))
    }
}
