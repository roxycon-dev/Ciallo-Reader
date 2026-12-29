package com.example.comments

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class Wenku8FailoverTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun switchesOn503AndPersistsWinnerAcrossInstancesAndPagination() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { secondary ->
                val cacheFile = directory.root.resolve("hosts.json")
                val origins = listOf(primary.url("/").toString(), secondary.url("/").toString())
                fun provider() = Wenku8CommentProvider(OkHttpClient(), primary.url("/"), primary.url("/"), 0,
                    HostFailover("wenku8", origins, CommentCacheStore(cacheFile))) { 100L }
                primary.enqueue(MockResponse().setResponseCode(503))
                val absolute = primary.url("/modules/article/reviews.php?aid=123&page=2")
                secondary.enqueue(gb("""<table class="grid"><tr><td><a href="reviewshow.php?rid=901">魔法之书</a></td>
                    <td>12/345</td><td>读者</td></tr></table><a href="$absolute">下一页</a>"""))
                secondary.enqueue(gb("""<table class="grid"><tr><td><a href="reviewshow.php?rid=902">回帖</a></td>
                    <td>1/2</td><td>读者</td></tr></table>"""))
                val first = provider().getBookReviews("123").commentValue()
                assertEquals("魔法之书", first.items.single().content)
                assertEquals("2", first.nextCursor)
                assertEquals("902", provider().getBookReviews("123", first.nextCursor).commentValue().items.single().id)
                assertEquals(1, primary.requestCount)
                assertEquals(2, secondary.requestCount)
            }
        }
    }

    @Test fun switchesOnTransportTimeout() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { secondary ->
                val client = OkHttpClient.Builder().callTimeout(500, TimeUnit.MILLISECONDS).build()
                val failover = HostFailover("wenku8", listOf(primary.url("/").toString(), secondary.url("/").toString()))
                val provider = Wenku8CommentProvider(client, primary.url("/"), primary.url("/"), 0, failover) { 100L }
                primary.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                secondary.enqueue(gb("""<table class="grid"><tr><td><a href="reviewshow.php?rid=901">讨论</a></td>
                    <td>1/2</td><td>读者</td></tr></table>"""))
                assertEquals("讨论", provider.getBookReviews("123").commentValue().items.single().content)
                assertEquals(1, primary.requestCount)
                assertEquals(1, secondary.requestCount)
            }
        }
    }

    @Test fun publicMirrorRetriesThroughDirectClientAfterTheProxyTimesOut() = runBlocking {
        MockWebServer().use { proxy ->
            MockWebServer().use { mirror ->
                val publicMirror = mirror.url("/").newBuilder().host("www.wenku8.cc").build()
                val client = OkHttpClient.Builder()
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.hostName, proxy.port)))
                    .dns(object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getLoopbackAddress())
                    })
                    .callTimeout(700, TimeUnit.MILLISECONDS)
                    .build()
                val provider = Wenku8CommentProvider(client, mirror.url("/"), publicMirror, 0) { 100L }
                proxy.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                mirror.enqueue(gb("""<table class="grid"><tr><td><a href="reviewshow.php?rid=901">讨论</a></td>
                    <td>1/2</td><td>读者</td></tr></table>"""))
                assertEquals("讨论", provider.getBookReviews("123").commentValue().items.single().content)
                assertEquals(1, proxy.requestCount)
                assertEquals(1, mirror.requestCount)
            }
        }
    }

    @Test fun directRetryOnlyAcceptsTimeoutsFromPublicMirrors() {
        val wrapped = IOException("transport", SocketTimeoutException())
        assertTrue(allowsWenku8DirectRetry("https://www.wenku8.net/".toHttpUrl(), wrapped))
        assertTrue(allowsWenku8DirectRetry("https://www.wenku8.cc/".toHttpUrl(), wrapped))
        assertFalse(allowsWenku8DirectRetry("http://localhost:1234/".toHttpUrl(), wrapped))
        assertFalse(allowsWenku8DirectRetry("https://www.wenku8.cc/".toHttpUrl(), IOException("HTTP 503")))
    }

    private fun gb(html: String) = MockResponse().setBody(Buffer().writeString(html, Charset.forName("GB18030")))
}
