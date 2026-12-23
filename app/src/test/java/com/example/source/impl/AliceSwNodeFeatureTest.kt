package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.library.AliceSwNodeManager
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AliceSwNodeFeatureTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clearState() {
        AliceSwEndpoints.clearFailedHostsForTests()
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alicesw_node_manager", Context.MODE_PRIVATE).edit().clear().commit()
        ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(emptyList()))
        AliceSwNodeManager.refreshKnownCache(context)
    }

    @After
    fun resetState() {
        ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(emptyList()))
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("alicesw_node_manager", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun reply(request: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
            .body(body.toResponseBody("text/html; charset=utf-8".toMediaType())).build()

    private fun installRule(hosts: String, publish: String) {
        val rule = ManagedNativeNovel.decode("alicesw", mapOf("hosts" to hosts, "publish" to publish))
        ManagedSourceCatalogRegistry.install(
            ManagedSourceCatalog(listOf(ManagedSourceEntry("alicesw", "novel", "爱丽丝书屋", null, null, nativeNovel = rule)))
        )
    }

    @Test
    fun resourceRuleCarriesHostsAndPublishPagesWithStrictValidation() {
        val rule = ManagedNativeNovel.decode(
            "alicesw",
            mapOf("hosts" to "www.alicesw.homes,alicesw2.homes", "publish" to "https://alicesw.net/,https://alicesw.click/"),
        )
        assertEquals("www.alicesw.homes,alicesw2.homes", rule["hosts"])
        assertEquals("https://alicesw.net/,https://alicesw.click/", rule["publish"])
        for (bad in listOf("https://www.alicesw.homes", "www.alicesw.homes,", "www.alicesw.homes,www.alicesw.homes",
            "Upper.alicesw.homes", "localhost", "a..homes")) {
            assertThrows(bad, IllegalArgumentException::class.java) {
                ManagedNativeNovel.decode("alicesw", mapOf("hosts" to bad))
            }
        }
        for (bad in listOf("http://alicesw.net/", "https://alicesw.net", "https://alicesw.net/path/",
            "https://u@alicesw.net/", "https://alicesw.net/,https://alicesw.net/")) {
            assertThrows(bad, IllegalArgumentException::class.java) {
                ManagedNativeNovel.decode("alicesw", mapOf("publish" to bad))
            }
        }
    }

    @Test
    fun resourceHostsOverridePresetAndCustomNodeWorksEverywhere() {
        installRule("remote-one.alicesw.homes,remote-two.homes", "https://alicesw.net/")
        assertEquals(listOf("remote-one.alicesw.homes", "remote-two.homes"), AliceSwEndpoints.configuredHosts())
        assertEquals(listOf("https://alicesw.net/"), AliceSwEndpoints.configuredPublishSeeds())

        assertTrue(AliceSwNodeManager.addCustomNode(context, "https://custom-alice.homes/reader"))
        assertTrue(AliceSwNodeManager.addCustomNode(context, "not a host") == false)
        assertEquals(listOf("custom-alice.homes"), AliceSwNodeManager.getCustomNodes(context))

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host == "custom-alice.homes") {
                reply(request, 200, "<html><title>爱丽丝书屋</title><script>self.__next_f</script></html>")
            } else reply(request, 503, "down")
        }.build()
        AliceSwNodeManager.selectNode(context, "custom-alice.homes", byUser = true)
        val endpoints = AliceSwEndpoints(context, client)
        assertEquals("https://custom-alice.homes", endpoints.currentBase())
        assertEquals("https://custom-alice.homes", runBlocking { endpoints.baseUrl() })
        assertTrue(AliceSwOfficialMetadata.isBrowserDestination("https://custom-alice.homes/books/123"))
        assertTrue(runBlocking { endpoints.probeHost("custom-alice.homes") })

        AliceSwNodeManager.removeCustomNode(context, "custom-alice.homes")
        assertNull(AliceSwNodeManager.getPinnedNode(context))
        assertNull(endpoints.currentBase())
        assertTrue(AliceSwNodeManager.getCustomNodes(context).isEmpty())
    }

    @Test
    fun publishPageDiscoveryAddsWwwAndApexRoutesAndPersistsThem() = runBlocking {
        installRule("alicesw-dead.homes", "https://alicesw.net/")
        val publishHtml = """
            <html><body><a href="https://www.alicesw7.homes">主用</a>
            <a href="https://www.alicesw.net">发布页</a></body></html>
        """.trimIndent()
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.host + request.url.encodedPath
            when {
                request.url.host == "alicesw.net" -> reply(request, 200, publishHtml)
                request.url.host == "alicesw-dead.homes" -> reply(request, 503, "down")
                request.url.host == "alicesw7.homes" || request.url.host == "www.alicesw7.homes" ->
                    reply(request, 200, "<html><title>爱丽丝书屋</title><script>self.__next_f</script></html>")
                else -> reply(request, 503, "down")
            }
        }.build()
        val endpoints = AliceSwEndpoints(context, client)
        val base = endpoints.baseUrl()
        assertTrue("应为发布页发现的线路：$base requests=$requests discovered=${AliceSwNodeManager.getDiscoveredNodes(context)}", base == "https://alicesw7.homes" || base == "https://www.alicesw7.homes")
        assertTrue(requests.any { it.startsWith("alicesw.net") })
        val discovered = AliceSwNodeManager.getDiscoveredNodes(context)
        assertTrue(discovered.contains("alicesw7.homes"))
        assertTrue(discovered.contains("www.alicesw7.homes"))
        assertTrue(discovered.none { it == "alicesw.net" || it == "www.alicesw.net" })
    }
}
