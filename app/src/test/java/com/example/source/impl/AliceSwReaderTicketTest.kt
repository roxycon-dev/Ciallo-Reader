package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** 爱丽丝书屋 2026-12 读者票据（antiBookSource）回归：无感换票、正文解密、票据复用与过期重换。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AliceSwReaderTicketTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val host = "alicesw-reader.example"

    private val auth = object : AliceSwAuthStore {
        private val data = mutableMapOf<String, String>()
        override fun read(key: String): String? = data[key]
        override fun write(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }

    @Before
    fun pinRoute() {
        AliceSwEndpoints.clearFailedHostsForTests()
        AliceSwSource.clearSharedTicketCache()
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", host)
            .putLong("timestamp", System.currentTimeMillis())
            .commit()
    }

    @After
    fun clearRoute() {
        AliceSwEndpoints.clearFailedHostsForTests()
        AliceSwSource.clearSharedTicketCache()
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun reply(request: Request, code: Int, body: String): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
            .message("fixture").body(body.toResponseBody()).build()

    @Test
    fun readerTicketIsRequestedOnceAndEncodedChapterDecodes() = runBlocking {
        val ticketCalls = AtomicInteger(0)
        val chapterTokens = mutableListOf<String?>()
        val before = System.currentTimeMillis() / 1000L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (req.url.encodedPath) {
                "/api/v1/reader/ticket" -> {
                    assertEquals("POST", req.method)
                    assertEquals("web-reader-1", req.header("X-Reader-Client"))
                    val json = JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                    val ts = json.getLong("ts")
                    val nonce = json.getString("nonce")
                    assertTrue("nonce 应为 16 位十六进制：$nonce", nonce.matches(Regex("""[0-9a-f]{16}""")))
                    assertTrue("ts 应为当前秒级时间戳", abs(ts - before) <= 30)
                    assertEquals(
                        AliceSwParser.readerTicketProof("web-reader-1", ts, nonce),
                        json.getString("sig")
                    )
                    ticketCalls.incrementAndGet()
                    reply(req, 200, """{"code":200,"data":{"expires_in":1200,"token":"v1.fixture-reader-token"}}""")
                }
                "/api/v1/chapters/27794930" -> {
                    val token = req.header("X-Reader-Token")
                    chapterTokens += token
                    if (token == null) {
                        reply(req, 403, """{"code":"READER_TICKET_REQUIRED","error":"请通过浏览器正常访问阅读页面"}""")
                    } else {
                        assertEquals("1", req.header("X-Reader-Shield"))
                        reply(
                            req, 200,
                            """{"code":200,"data":{"can_read":true,"content":"","content_encoded":"bPnPJQvFUPfckRarhlYFGt7H4PH5rlcxNvFMH55T5jf2uS140g==","content_nonce":"00112233445566778899aabbccddeeff"}}"""
                        )
                    }
                }
                "/api/v1/chapters/27670877" -> {
                    assertEquals("v1.fixture-reader-token", req.header("X-Reader-Token"))
                    assertEquals("1", req.header("X-Reader-Shield"))
                    reply(req, 200, """{"code":200,"data":{"can_read":true,"content":"<p>第二章 正文。</p>"}}""")
                }
                else -> error("Unexpected request ${req.url.encodedPath}")
            }
        }.build()
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        val first = source.getChapterText("27794930")
        assertEquals("第一段。\n\n第二段内容。", (first as SourceResult.Success).data)
        val second = source.getChapterText("27670877")
        assertEquals("第二章 正文。", (second as SourceResult.Success).data)
        assertEquals(listOf(null, "v1.fixture-reader-token"), chapterTokens)
        assertEquals("票据应在会话内复用，不重复申请", 1, ticketCalls.get())
    }

    @Test
    fun rejectedCachedTicketIsRefreshedOnce() = runBlocking {
        val ticketCalls = AtomicInteger(0)
        val tokens = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (req.url.encodedPath) {
                "/api/v1/reader/ticket" -> {
                    ticketCalls.incrementAndGet()
                    reply(req, 200, """{"code":200,"data":{"expires_in":1200,"token":"v1.token-${ticketCalls.get()}"}}""")
                }
                "/api/v1/chapters/1" -> {
                    val token = req.header("X-Reader-Token")
                    tokens += token
                    when (token) {
                        null -> reply(req, 403, """{"code":"READER_TICKET_REQUIRED","error":"请通过浏览器正常访问阅读页面"}""")
                        "v1.token-1" -> reply(req, 200, """{"code":200,"data":{"can_read":true,"content":"<p>第一章 正文。</p>"}}""")
                        else -> reply(req, 403, """{"code":"READER_TICKET_REQUIRED"}""")
                    }
                }
                "/api/v1/chapters/2" -> {
                    val token = req.header("X-Reader-Token")
                    tokens += token
                    if (token == "v1.token-2") {
                        reply(req, 200, """{"code":200,"data":{"can_read":true,"content":"<p>第二章 正文。</p>"}}""")
                    } else {
                        reply(req, 403, """{"code":"READER_TICKET_REQUIRED"}""")
                    }
                }
                else -> error("Unexpected request ${req.url.encodedPath}")
            }
        }.build()
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        assertEquals("第一章 正文。", (source.getChapterText("1") as SourceResult.Success).data)
        // 缓存票据被服务端判失效：重新换票并只重试一次。
        assertEquals("第二章 正文。", (source.getChapterText("2") as SourceResult.Success).data)
        assertEquals(listOf<String?>(null, "v1.token-1", "v1.token-1", "v1.token-2"), tokens)
        assertEquals(2, ticketCalls.get())
    }

    @Test
    fun guestLimitAfterTicketKeepsLoginGuidance() = runBlocking {
        val ticketCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (req.url.encodedPath) {
                "/api/v1/reader/ticket" -> {
                    ticketCalls.incrementAndGet()
                    reply(req, 200, """{"code":200,"data":{"expires_in":1200,"token":"v1.guest-token"}}""")
                }
                "/api/v1/chapters/87003440" -> {
                    if (req.header("X-Reader-Token") == null) {
                        reply(req, 403, """{"code":"READER_TICKET_REQUIRED","error":"请通过浏览器正常访问阅读页面"}""")
                    } else {
                        reply(
                            req, 401,
                            """{"code":"GUEST_LOGIN_REQUIRED","error":"本作品前 3 章可免登录阅读","guest_free_chapters":3,"guest_mode":"first_chapters"}"""
                        )
                    }
                }
                else -> error("Unexpected request ${req.url.encodedPath}")
            }
        }.build()
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, auth)
        val result = source.getChapterText("87003440")
        assertTrue(result is SourceResult.Error)
        val error = (result as SourceResult.Error).exception
        assertEquals("应保留游客限制的登录提示，而不是票据错误：$error", true, error is SourceException.ParseError)
        assertTrue(error.message.orEmpty().contains("前 3 章"))
        assertTrue(error.message.orEmpty().contains("登录"))
        assertEquals(1, ticketCalls.get())
    }

    @Test
    fun failoverOn403SwitchesToHealthyPresetMirror() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit().clear().commit()
        val requestedHosts = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val reqHost = req.url.host
            requestedHosts += "$reqHost${req.url.encodedPath}"
            when {
                req.url.encodedPath == "/" -> {
                    val status = if (reqHost == "alicesw4.homes" || reqHost == "alicesw5.homes") 200 else 503
                    reply(
                        req,
                        status,
                        if (status == 200) "<html><title>AliceSw</title><script>self.__next_f=[]</script></html>" else "down"
                    )
                }
                reqHost == "alicesw4.homes" -> {
                    reply(req, 403, "<html>403 Forbidden</html>")
                }
                reqHost == "alicesw5.homes" && (req.url.encodedPath == "/api/v1/books/123" || req.url.encodedPath == "/api/v1/books/123/chapters") -> {
                    val body = if (req.url.encodedPath.endsWith("/chapters")) {
                        """{"code":200,"data":[{"id":10,"chapter_no":1,"title":"第一章","word_count":12}]}"""
                    } else {
                        """{"code":200,"data":{"id":123,"title":"测试小说","author":"作者A","chapter_count":1,"chapters":[{"id":10,"chapter_no":1,"title":"第一章","word_count":12}]}}"""
                    }
                    reply(req, 200, body)
                }
                reqHost == "alicesw5.homes" && req.url.encodedPath == "/api/v1/reader/ticket" -> {
                    reply(req, 200, """{"code":200,"data":{"expires_in":1200,"token":"v1.fixture-reader-token"}}""")
                }
                reqHost == "alicesw5.homes" && req.url.encodedPath == "/api/v1/chapters/1" -> {
                    if (req.header("X-Reader-Token") != "v1.fixture-reader-token") {
                        reply(req, 403, """{"code":"READER_TICKET_REQUIRED","error":"ticket required"}""")
                    } else {
                        val body = JSONObject().put("code", 200).put(
                            "data",
                            JSONObject()
                                .put("chapter_no", 1)
                                .put("title", "第一章")
                                .put("content_encoded", "bPnPJQvFUPfckRarhlYFGt7H4PH5rlcxNvFMH55T5jf2uS140g==")
                                .put("content_nonce", "00112233445566778899aabbccddeeff")
                        ).toString()
                        reply(req, 200, body)
                    }
                }
                else -> reply(req, 503, "unavailable")
            }
        }.build()
        val endpoints = AliceSwEndpoints(context, client)
        val source = AliceSwSource(context, endpoints, client, auth)
        val chapters = source.getChapters("123")
        assertTrue("目录应在 403 故障转移后成功: $chapters", chapters is SourceResult.Success)
        assertEquals(1, (chapters as SourceResult.Success).data.size)
        val text = source.getChapterText("1")
        assertEquals(
            "第一段。\n\n第二段内容。",
            (text as? SourceResult.Success)?.data
        )
        assertTrue(requestedHosts.any { it.startsWith("alicesw4.homes") })
        assertTrue(requestedHosts.any { it.startsWith("alicesw5.homes") })
    }
}
