package com.example.source.network

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.ProxyInfo
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import com.example.source.impl.PublicNovelSite
import com.example.source.impl.PublicNovelSource
import com.example.source.impl.WebNovelSite
import com.example.source.impl.WebNovelSource
import com.example.source.impl.Wenku8LibrarySource
import com.example.source.sync.UnifiedSourceRepoFetcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager

/** Opt-in live verification against real direct (no-VPN) network connectivity. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [NoVpnLiveVerificationTest.ProxyConnectivityShadow::class])
class NoVpnLiveVerificationTest {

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
        assumeTrue("Opt-in live no-VPN check", System.getenv("CIALLO_NO_VPN_LIVE") == "1")
        context = ApplicationProvider.getApplicationContext()
        ProxyConnectivityShadow.systemProxy = null
        GlobalNetworkPolicy.initialize(context, NetworkSettingsStore.get(context))
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))
        DirectRouteRegistry.resetToBuiltIn()
    }

    @After
    fun tearDown() {
        ProxyConnectivityShadow.systemProxy = null
        GlobalNetworkPolicy.update(NetworkSettings())
        DirectRouteRegistry.resetToBuiltIn()
    }

    @Test
    fun v6SourceRepoSyncWorksWithoutVpn() {
        val fetched = UnifiedSourceRepoFetcher().fetch(
            installed = null,
            cachedDirectRoutesProvider = { _, _ -> null },
            cachedBlobProvider = { _, _ -> null },
        )
        println(
            "NoVPN repo sync OK: rev=${fetched.manifest.revision}, " +
                "version=${fetched.manifest.version}, sources=${fetched.manifest.sources.size}, " +
                "jsBlobs=${fetched.scriptsBySha.size}, directRoutesBytes=${fetched.directRoutesBytes?.size}",
        )
        assertTrue("Expected >= 30 sources, got ${fetched.manifest.sources.size}", fetched.manifest.sources.size >= 30)
        assertTrue("Expected JS blobs downloaded", fetched.scriptsBySha.isNotEmpty())
        assertNotNull("Expected directRoutesBytes", fetched.directRoutesBytes)
        val table = DirectRouteCodec.decode(fetched.directRoutesBytes!!)
        assertTrue("Expected direct routes", table.routes.isNotEmpty())
        println("NoVPN direct routes decoded: rev=${table.revision}, routes=${table.routes.size}")
    }

    @Test
    fun alreadyBuiltNovelSourcesRecoverAfterVpnTurnsOffAndDeadSystemProxy() = runBlocking {
        // Simulate a VPN proxy present when app starts and sources are constructed.
        ProxyConnectivityShadow.systemProxy = ProxyInfo.buildDirectProxy("127.0.0.1", 19999)
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.SYSTEM))

        val ihuaben = PublicNovelSource(context, PublicNovelSite.IHUABEN)
        val sudugu = WebNovelSource(context, WebNovelSite.SUDUGU)
        val dingdian = WebNovelSource(context, WebNovelSite.DINGDIAN888)
        val wenku8 = Wenku8LibrarySource(context)

        // Sub-case A: stale dead proxy is still returned by ConnectivityManager.defaultProxy.
        val ihuabenResult = ihuaben.search("斗")
        println("NoVPN dead-proxy recovery ihuaben => ${summarize(ihuabenResult)}")
        assertTrue("ihuaben failed with stale dead proxy: $ihuabenResult", ihuabenResult is SourceResult.Success && ihuabenResult.data.isNotEmpty())
        assertNull("Dead system proxy must be cooled down", GlobalNetworkPolicy.activeSystemProxy())
        assertFalse("DirectRouteInterceptor must unlock after dead proxy", DirectRouteInterceptor.shouldBypass())

        // Sub-case B: VPN cleanly turned off (defaultProxy == null + onNetworkChanged()).
        ProxyConnectivityShadow.systemProxy = null
        GlobalNetworkPolicy.onNetworkChanged()

        val suduguResult = sudugu.search("斗罗")
        val dingdianResult = dingdian.search("斗")
        val wenku8Result = wenku8.search("魔")
        println("NoVPN after-VPN-off sudugu => ${summarize(suduguResult)}")
        println("NoVPN after-VPN-off dingdian888 => ${summarize(dingdianResult)}")
        println("NoVPN after-VPN-off wenku8_library => ${summarize(wenku8Result)}")

        assertTrue("sudugu failed: $suduguResult", suduguResult is SourceResult.Success && suduguResult.data.isNotEmpty())
        assertTrue("dingdian888 failed: $dingdianResult", dingdianResult is SourceResult.Success && dingdianResult.data.isNotEmpty())
        assertTrue("wenku8_library failed: $wenku8Result", wenku8Result is SourceResult.Success && wenku8Result.data.isNotEmpty())
    }

    @Test
    fun dohAliDnspodAndCloudflareFallbackWorkWithoutVpn() = runBlocking {
        // AliDNS /resolve
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT, dohEnabled = true, dohProvider = DohProvider.ALI))
        val aliAddrs = NetworkDns.dynamicDns().lookup("www.ihuaben.com")
        println("NoVPN DoH ALI www.ihuaben.com => ${aliAddrs.map { it.hostAddress }}")
        assertTrue(aliAddrs.isNotEmpty())
        val aliSearch = PublicNovelSource(context, PublicNovelSite.IHUABEN).search("斗")
        println("NoVPN DoH ALI ihuaben search => ${summarize(aliSearch)}")
        assertTrue(aliSearch is SourceResult.Success && aliSearch.data.isNotEmpty())

        // DNSPod
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT, dohEnabled = true, dohProvider = DohProvider.DNSPOD))
        val dnspodAddrs = NetworkDns.dynamicDns().lookup("www.ihuaben.com")
        println("NoVPN DoH DNSPOD www.ihuaben.com => ${dnspodAddrs.map { it.hostAddress }}")
        assertTrue(dnspodAddrs.isNotEmpty())

        // Cloudflare (blocked/reset directly without VPN -> must fall back cleanly to system DNS)
        GlobalNetworkPolicy.update(NetworkSettings(proxyMode = ProxyMode.DIRECT, dohEnabled = true, dohProvider = DohProvider.CLOUDFLARE))
        val cfAddrs = NetworkDns.dynamicDns().lookup("www.ihuaben.com")
        println("NoVPN DoH CLOUDFLARE fallback www.ihuaben.com => ${cfAddrs.map { it.hostAddress }}")
        assertTrue(cfAddrs.isNotEmpty())
        val cfSearch = PublicNovelSource(context, PublicNovelSite.IHUABEN).search("斗")
        println("NoVPN DoH CLOUDFLARE fallback ihuaben search => ${summarize(cfSearch)}")
        assertTrue(cfSearch is SourceResult.Success && cfSearch.data.isNotEmpty())
    }

    private fun summarize(result: SourceResult<List<com.example.source.SearchBook>>): String = when (result) {
        is SourceResult.Success -> "OK (${result.data.size} books, first='${result.data.firstOrNull()?.title.orEmpty()}')"
        is SourceResult.Error -> "ERROR (${result.exception::class.simpleName}: ${result.exception.message})"
    }
}
