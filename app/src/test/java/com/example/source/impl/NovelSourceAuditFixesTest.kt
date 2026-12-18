package com.example.source.impl

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.download.CopyMangaNovelEpub
import com.example.download.DownloadWorker
import com.example.download.GuestNovelCheckpoint
import com.example.download.GuestNovelIntegrity
import com.example.download.IxdzsEpub
import com.example.download.AliceSwEpub
import com.example.source.LoginCredential
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.hasMissingNovelContent
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NovelSourceAuditFixesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    @Test
    fun ixdzsUsesMainHostChaptersAndResumableEpubWithoutTxtArchive() = runBlocking {
        val chapterCalls = ConcurrentHashMap<String, Int>()
        var failChapter2Once = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val body = when {
                path == "/bsearch" ->
                    """<div class="l-info"><h3 class="bname"><a href="/read/123/">测试小说</a></h3><span class="bauthor">作者A</span><p class="l-p2">简介</p></div>"""
                path == "/read/123/" ->
                    """<div class="novel"><div class="n-text"><h1>测试小说</h1><a class="bauthor">作者A</a><p>最新:第2章 结束</p><p>更新:2026-12-09</p></div></div><p id="intro">详细简介</p>"""
                path == "/novel/clist/" -> JSONObject()
                    .put("rs", 200)
                    .put(
                        "data",
                        JSONArray()
                            .put(JSONObject().put("ctype", "1").put("ordernum", "0").put("title", "第一卷"))
                            .put(JSONObject().put("ctype", "0").put("ordernum", "1").put("title", "第1章 开始"))
                            .put(JSONObject().put("ctype", "0").put("ordernum", "2").put("title", "第2章 结束"))
                    )
                    .toString()
                path == "/read/123/p1.html" -> {
                    chapterCalls.merge("p1", 1, Int::plus)
                    """<section><p>第一章第一段中文正文。</p><p>第一章第二段。</p></section>"""
                }
                path == "/read/123/p2.html" -> {
                    chapterCalls.merge("p2", 1, Int::plus)
                    if (failChapter2Once) {
                        failChapter2Once = false
                        throw IOException("transient connection drop")
                    }
                    """<section><p>第二章完整中文正文。</p></section>"""
                }
                else -> error("Unexpected request: ${req.url}")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        val source = IxdzsSource(context, "https://ixdzs8.com/".toHttpUrl(), client)
        assertTrue(source.capabilities.supportOnlineText)
        assertEquals("epub", value(source.search("测试小说")).single().format)
        val detail = value(source.getDetail("123"))
        assertEquals("epub", detail.format)
        val toc = value(source.getChapters("123"))
        assertEquals(2, toc.size)
        assertEquals("第一卷", toc.first().volume)
        assertEquals("123/p1", toc[0].id)
        val download = value(source.getDownloadInfo("123"))
        assertEquals("epub", download.format)
        assertTrue(download.url.endsWith("#${IxdzsSource.EPUB_MARKER}"))

        val target = File.createTempFile("ixdzs-audit", ".epub", context.cacheDir)
        target.delete()
        try {
            // Note: IxdzsSource.page uses guestNovelIoRetry; ensure a persistent IO failure triggers checkpoint resume
            val failingClient = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                if (req.url.encodedPath == "/read/123/p2.html") throw IOException("persistent p2 error")
                client.interceptors.first().let {
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(
                            when (req.url.encodedPath) {
                                "/read/123/" -> """<div class="novel"><div class="n-text"><h1>测试小说</h1><a class="bauthor">作者A</a></div></div><p id="intro">详细简介</p>"""
                                "/novel/clist/" -> JSONObject().put("rs", 200).put(
                                    "data",
                                    JSONArray()
                                        .put(JSONObject().put("ctype", "0").put("ordernum", "1").put("title", "第1章 开始"))
                                        .put(JSONObject().put("ctype", "0").put("ordernum", "2").put("title", "第2章 结束"))
                                ).toString()
                                "/read/123/p1.html" -> {
                                    chapterCalls.merge("p1_run1", 1, Int::plus)
                                    """<section><p>第一章第一段中文正文。</p></section>"""
                                }
                                else -> ""
                            }.toResponseBody()
                        ).build()
                }
            }.build()
            val failingSource = IxdzsSource(context, "https://ixdzs8.com/".toHttpUrl(), failingClient)
            try {
                IxdzsEpub.write(failingSource, download.url, target) { _, _ -> }
                fail("Expected p2 failure")
            } catch (_: IOException) {
            }
            assertEquals(1, chapterCalls["p1_run1"]?.let { if (it >= 1) 1 else 0 })
            val beforeResumeCalls = chapterCalls.getOrDefault("p1", 0)
            IxdzsEpub.write(source, download.url, target) { _, _ -> }
            assertEquals("Chapter 1 from checkpoint must not re-fetch", beforeResumeCalls, chapterCalls.getOrDefault("p1", 0))
            val summary = GuestNovelIntegrity.epub(target)
            assertEquals(listOf("第1章 开始", "第2章 结束"), summary.titles)
        } finally {
            target.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test
    fun txtIntegrityToleratesEchoedHeadingButRejectsEmptyChapter() {
        val validFile = File.createTempFile("txt-echo", ".txt", context.cacheDir)
        val emptyFile = File.createTempFile("txt-empty", ".txt", context.cacheDir)
        try {
            validFile.writeText(
                "第1章 奇遇无处不在\n\u3000\u3000第1章奇遇无处不在\n\u3000\u3000正文内容继续。\n第2章 下章\n\u3000\u3000第二章正文。\n",
                Charsets.UTF_8
            )
            GuestNovelIntegrity.text(validFile)

            emptyFile.writeText(
                "第1章 只有标题\n第2章 下章\n\u3000\u3000第二章正文。\n",
                Charsets.UTF_8
            )
            val err = assertThrows(IllegalArgumentException::class.java) {
                GuestNovelIntegrity.text(emptyFile)
            }
            assertTrue(err.message.orEmpty().contains("只有标题，没有正文"))
        } finally {
            validFile.delete()
            emptyFile.delete()
        }
    }

    @Test
    fun quanbenExpandsLongCatalogViaListJsonp() = runBlocking {
        val listHtml = """
            <html><body>
            <div class="list3"><a href="/n/testbook/1.html">第1章</a></div>
            <div id="more"><a href="javascript:void(0)" onclick="load_more('3')">展开完整列表</a></div>
            <script>var callback='4ebc81';</script>
            </body></html>
        """.trimIndent()
        val fullListContent = """
            <ul class="list3">
                <li><a href="/n/testbook/1.html">第1章 初始</a></li>
                <li><a href="/n/testbook/50.html">第50章 中段</a></li>
                <li><a href="/n/testbook/1000.html">第1000章 终局</a></li>
            </ul>
        """.trimIndent()
        val expectedB = PublicNovelSource.quanbenEncodeCallback("4ebc81")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val body = when {
                url.encodedPath == "/n/testbook/list.html" -> listHtml
                url.encodedPath == "/index.php" && url.queryParameter("a") == "list.jsonp" -> {
                    assertEquals("3", url.queryParameter("book_id"))
                    assertEquals("4ebc81", url.queryParameter("callback"))
                    assertEquals(expectedB, url.queryParameter("b"))
                    // 站点当前 JSONP 包装为 d<callback>({...})（函数名 d4ebc81）。
                    "d4ebc81(${JSONObject().put("id", "3").put("content", fullListContent)})"
                }
                else -> error("Unexpected URL $url")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        val source = PublicNovelSource(context, PublicNovelSite.QUANBEN, client = client)
        val toc = value(source.getChapters("testbook"))
        assertEquals(listOf("第1章 初始", "第50章 中段", "第1000章 终局"), toc.map { it.title })
    }

    @Test
    fun sfacgAndIhuabenShowDetailNoticeOnVipBooksWhileRejectingIncompleteDownload() = runBlocking {
        val sfClient = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val html = when (path) {
                "/b/999/" -> """<h1 class="book_newtitle">SF试读作品</h1><div class="book_info3">测试作者 / 连载</div><div class="book_Profile">简介内容</div>"""
                "/i/999/" -> """<div class="mulu_list"><a href="/c/1001/"><span class="icon-lock2">VIP</span>第10章</a></div>"""
                else -> error("Unexpected URL $path")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(html.toResponseBody()).build()
        }.build()
        val sfacg = PublicNovelSource(context, PublicNovelSite.SFACG, client = sfClient)
        val detail = value(sfacg.getDetail("999"))
        assertEquals("SF试读作品", detail.title)
        assertTrue(detail.novelInfo?.notice.orEmpty().contains("VIP"))
        assertTrue(sfacg.getChapters("999") is SourceResult.Error)

        val ihClient = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val body = when (path) {
                "/book/888.html" -> """<h1>话本测试书</h1><a href="https://user.ihuaben.com/123">作者B</a><div class="bookintro">简介</div>"""
                "/book/chapters/888" -> JSONObject().put("code", 0).put(
                    "chapters",
                    JSONArray().put(
                        JSONObject().put("chapterType", "VIP").put("status", "PUBLISHED")
                            .put("bookId", "888").put("chapterId", 1).put("title", "第1章")
                    )
                ).toString()
                else -> error("Unexpected URL $path")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val ihuaben = PublicNovelSource(context, PublicNovelSite.IHUABEN, client = ihClient)
        val ihDetail = value(ihuaben.getDetail("888"))
        assertEquals("话本测试书", ihDetail.title)
        assertTrue(ihDetail.novelInfo?.notice.orEmpty().contains("付费"))
        assertTrue(ihuaben.getChapters("888") is SourceResult.Error)
    }

    @Test
    fun aliceSw401GuestLimitPreservesEndpointHealthAndSupportsLoginRefresh() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "alicesw1.homes")
            .putLong("timestamp", System.currentTimeMillis())
            .commit()

        val memoryStore = object : AliceSwAuthStore {
            private val data = ConcurrentHashMap<String, String>()
            override fun read(key: String): String? = data[key]
            override fun write(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        val refreshCount = AtomicInteger(0)
        val loginCalls = AtomicInteger(0)
        val samplePngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC"
        val probeClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(500).message("No Probe").body("".toResponseBody()).build()
        }.build()
        val endpoints = AliceSwEndpoints(context, probeClient)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val auth = req.header("Authorization").orEmpty()
            when {
                path == "/api/v1/auth/captcha" -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .header("Set-Cookie", "server_name_session=sticky123; Max-Age=86400; httponly; path=/")
                    .body(
                        JSONObject().put(
                            "data",
                            JSONObject().put("captcha_id", "cap-1")
                                .put("image", "data:image/png;base64,$samplePngBase64")
                                .put("expires_in", 300)
                        ).toString().toResponseBody()
                    ).build()
                path == "/api/v1/auth/login" -> {
                    loginCalls.incrementAndGet()
                    assertEquals("server_name_session=sticky123", req.header("Cookie"))
                    assertEquals("https://alicesw1.homes", req.header("Origin"))
                    val buf = okio.Buffer()
                    req.body!!.writeTo(buf)
                    val bodyJson = JSONObject(buf.readUtf8())
                    assertEquals("u@example.com", bodyJson.optString("email"))
                    assertEquals("pw", bodyJson.optString("password"))
                    assertEquals("cap-1", bodyJson.optString("captcha_id"))
                    if (bodyJson.optString("captcha_answer") == "WRONG") {
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                            .code(400).message("Bad Request")
                            .body(
                                JSONObject().put("code", 400)
                                    .put("error", "图片验证码错误，请重新输入")
                                    .put("message", "CAPTCHA_INVALID")
                                    .toString().toResponseBody()
                            ).build()
                    } else {
                        assertEquals("AB12", bodyJson.optString("captcha_answer"))
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK")
                            .body(
                                JSONObject().put(
                                    "data",
                                    JSONObject()
                                        .put("user", JSONObject().put("id", 1))
                                        .put(
                                            "tokens",
                                            JSONObject().put("access_token", "expired-or-first-token")
                                                .put("refresh_token", "refresh-1")
                                        )
                                ).toString().toResponseBody()
                            ).build()
                    }
                }
                path == "/api/v1/auth/refresh" -> {
                    refreshCount.incrementAndGet()
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK")
                        .body(
                            JSONObject().put(
                                "data",
                                JSONObject().put("access_token", "fresh-token")
                                    .put("refresh_token", "refresh-2")
                            ).toString().toResponseBody()
                        ).build()
                }
                path == "/api/v1/chapters/400" && auth != "Bearer fresh-token" -> {
                    val msg = if (auth.isBlank()) {
                        JSONObject().put("code", "GUEST_LOGIN_REQUIRED").put("error", "本作品前 3 章可免登录阅读")
                    } else {
                        JSONObject().put("code", "UNAUTHORIZED").put("error", "token expired")
                    }
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                        .code(401).message("Unauthorized")
                        .body(msg.toString().toResponseBody()).build()
                }
                path == "/api/v1/chapters/400" -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(
                        JSONObject().put(
                            "data",
                            JSONObject().put("can_read", true).put("content", "<p>登录后第4章完整正文。</p>")
                        ).toString().toResponseBody()
                    ).build()
                else -> error("Unexpected request $path")
            }
        }.build()

        val source = AliceSwSource(context, endpoints, client, memoryStore)
        assertTrue(source.loginRequiresCaptcha)
        // Guest hit on chapter 4 must fail with login guidance, NOT BookNotFound, and NOT clear current endpoint.
        val err = (source.getChapterText("400") as SourceResult.Error).exception
        assertTrue("Expected ParseError with login hint, got $err", err is SourceException.ParseError)
        assertTrue(err.message.orEmpty().contains("登录"))
        assertEquals("https://alicesw1.homes", endpoints.currentBase())

        // Missing captcha must fail locally with NEEDS_VERIFICATION before sending blind login request.
        val missingCap = (source.login(LoginCredential(username = "u@example.com", password = "pw")) as SourceResult.Error).exception
        assertTrue(missingCap is SourceException.LoginError)
        assertEquals(SourceException.LoginFailureKind.NEEDS_VERIFICATION, (missingCap as SourceException.LoginError).kind)
        assertEquals(0, loginCalls.get())

        // Fetch captcha and test wrong captcha classification.
        val challenge = value(source.fetchLoginCaptcha())
        assertEquals("cap-1", challenge.id)
        assertEquals(4, challenge.maxLength)
        assertArrayEquals(Base64.decode(samplePngBase64, Base64.DEFAULT), challenge.imageBytes)

        val badCap = (source.login(
            LoginCredential(
                username = "u@example.com",
                password = "pw",
                extraData = mapOf(
                    LoginCredential.EXTRA_CAPTCHA_ID to challenge.id,
                    LoginCredential.EXTRA_CAPTCHA_ANSWER to "WRONG"
                )
            )
        ) as SourceResult.Error).exception
        assertEquals(SourceException.LoginFailureKind.NEEDS_VERIFICATION, (badCap as SourceException.LoginError).kind)

        // Fetch fresh captcha after failed attempt before submitting valid captcha.
        val challenge2 = value(source.fetchLoginCaptcha())

        // Login with valid lowercase/whitespace captcha normalizes to uppercase AB12, triggers 401 refresh flow, and reads chapter 4.
        assertEquals(
            SourceResult.Success(true),
            source.login(
                LoginCredential(
                    username = "u@example.com",
                    password = "pw",
                    extraData = mapOf(
                        LoginCredential.EXTRA_CAPTCHA_ID to challenge2.id,
                        LoginCredential.EXTRA_CAPTCHA_ANSWER to " ab12 "
                    )
                )
            )
        )
        assertTrue(source.isLoggedIn())
        assertEquals("登录后第4章完整正文。", value(source.getChapterText("400")))
        assertEquals(1, refreshCount.get())
    }

    @Test
    fun aliceSwRejectsBrowserCookiesValidatesBearerJwtAndProactivelyRefreshesExpiredToken() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "alicesw1.homes")
            .putLong("timestamp", System.currentTimeMillis())
            .commit()

        fun makeJwt(tokenType: String, expEpochSeconds: Long): String {
            fun b64(json: String): String = Base64.encodeToString(
                json.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            val header = b64("""{"alg":"HS256","typ":"JWT"}""")
            val payload = b64(
                JSONObject().put("user_id", 42).put("token_type", tokenType)
                    .put("exp", expEpochSeconds).toString()
            )
            return "$header.$payload.testsig"
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val validAccess = makeJwt("access", nowSec + 7200)
        val expiredAccess = makeJwt("access", nowSec - 60)
        val rotatedAccess = makeJwt("access", nowSec + 7200)
        val refreshJwt = makeJwt("refresh", nowSec + 86400 * 30)
        val rotatedRefresh = makeJwt("refresh", nowSec + 86400 * 30)

        val memoryStore = object : AliceSwAuthStore {
            private val data = ConcurrentHashMap<String, String>()
            override fun read(key: String): String? = data[key]
            override fun write(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        val probeClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(500).message("No Probe").body("".toResponseBody()).build()
        }.build()
        val refreshHits = AtomicInteger(0)
        val chapterAuthHeaders = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val auth = req.header("Authorization").orEmpty()
            when (path) {
                "/api/v1/users/me" -> if (auth == "Bearer $validAccess" || auth == "Bearer $rotatedAccess") {
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":200,"data":{"id":42}}""".toResponseBody()).build()
                } else {
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                        .body("""{"error":"未提供认证信息"}""".toResponseBody()).build()
                }
                "/api/v1/auth/refresh" -> {
                    refreshHits.incrementAndGet()
                    val buf = okio.Buffer()
                    req.body!!.writeTo(buf)
                    val rToken = JSONObject(buf.readUtf8()).optString("refresh_token")
                    if (rToken == refreshJwt) {
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(
                                JSONObject().put(
                                    "data",
                                    JSONObject().put("access_token", rotatedAccess)
                                        .put("refresh_token", rotatedRefresh)
                                ).toString().toResponseBody()
                            ).build()
                    } else {
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                            .body("""{"error":"无效的刷新令牌"}""".toResponseBody()).build()
                    }
                }
                "/api/v1/chapters/500" -> {
                    chapterAuthHeaders += auth
                    assertEquals("Proactive refresh must upgrade expired access token before chapter request", "Bearer $rotatedAccess", auth)
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(
                            JSONObject().put(
                                "data",
                                JSONObject().put("can_read", true).put("content", "<p>主动续期后首跳成功。</p>")
                            ).toString().toResponseBody()
                        ).build()
                }
                else -> error("Unexpected request: $path")
            }
        }.build()

        val source = AliceSwSource(context, AliceSwEndpoints(context, probeClient), client, memoryStore)
        assertTrue(source.loginUsesBearerToken)

        // 1. Browser preference cookies must be rejected and never saved.
        val cookieRes = source.login(LoginCredential(cookie = "nb_in=1; zh=hans"))
        assertTrue(cookieRes is SourceResult.Error)
        assertTrue((cookieRes as SourceResult.Error).exception.message.orEmpty().contains("JWT"))
        assertFalse(source.isLoggedIn())
        assertNull(memoryStore.read(AliceSwSource.SECRET_COOKIE))

        // 2. Invalid/expired access_token without refresh_token must be rejected.
        val badTokenRes = source.login(LoginCredential(cookie = "Bearer $expiredAccess"))
        assertTrue(badTokenRes is SourceResult.Error)
        assertFalse(source.isLoggedIn())

        // 3. Valid Bearer access_token passes /users/me check and marks logged in.
        assertEquals(SourceResult.Success(true), source.login(LoginCredential(cookie = "Bearer $validAccess")))
        assertTrue(source.isLoggedIn())

        // Simulate 2-hour expiry on stored access_token with no refresh_token -> isLoggedIn() reports false.
        memoryStore.write(AliceSwSource.SECRET_ACCESS_TOKEN, expiredAccess)
        assertFalse(source.isLoggedIn())

        // 4. Pasting expired access_token alongside valid refresh_token validates via /auth/refresh and proactively stores fresh tokens.
        memoryStore.remove(AliceSwSource.SECRET_ACCESS_TOKEN)
        assertEquals(
            SourceResult.Success(true),
            source.login(LoginCredential(cookie = "access_token=$expiredAccess; refresh_token=$refreshJwt"))
        )
        assertEquals(rotatedAccess, memoryStore.read(AliceSwSource.SECRET_ACCESS_TOKEN))
        assertEquals(rotatedRefresh, memoryStore.read(AliceSwSource.SECRET_REFRESH_TOKEN))
        assertEquals(1, refreshHits.get())

        // 5. Stored expired access_token + refresh_token proactively refreshes BEFORE calling /api/v1/chapters/500 (zero 401).
        memoryStore.write(AliceSwSource.SECRET_ACCESS_TOKEN, expiredAccess)
        memoryStore.write(AliceSwSource.SECRET_REFRESH_TOKEN, refreshJwt)
        assertTrue(source.isLoggedIn())
        assertEquals("主动续期后首跳成功。", value(source.getChapterText("500")))
        assertEquals(listOf("Bearer $rotatedAccess"), chapterAuthHeaders)
        assertEquals(2, refreshHits.get())
    }

    @Test
    fun allBuiltInNovelSourcesWithCaptchaFlagExposeCaptchaApiAndRejectBlindSubmit() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "alicesw1.homes")
            .putLong("timestamp", System.currentTimeMillis())
            .commit()
        val pngB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC"
        val mockClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            if (req.url.encodedPath == "/api/v1/auth/captcha") {
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(JSONObject().put("data", JSONObject().put("captcha_id", "c-contract").put("image", "data:image/png;base64,$pngB64")).toString().toResponseBody())
                    .build()
            } else {
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(500).message("No Probe").body("".toResponseBody()).build()
            }
        }.build()
        val memoryStore = object : AliceSwAuthStore {
            private val data = ConcurrentHashMap<String, String>()
            override fun read(key: String): String? = data[key]
            override fun write(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        }
        val builtInNovelSources = listOf(
            AutoNovelSource(context),
            Wenku8LibrarySource(context),
            IxdzsSource(context),
            CopyMangaNovelSource(context),
            XbookcnSource(context),
            AliceSwSource(context, AliceSwEndpoints(context, mockClient), mockClient, memoryStore),
        ) + PublicNovelSources.all(context) + WebNovelSources.all(context)

        assertTrue(builtInNovelSources.any { it.id == "alicesw" && it.loginRequiresCaptcha })
        for (source in builtInNovelSources.filter { it.loginRequiresCaptcha }) {
            val fetched = source.fetchLoginCaptcha()
            assertTrue("${source.id} declared loginRequiresCaptcha=true but fetchLoginCaptcha failed: $fetched", fetched is SourceResult.Success)
            val err = source.login(LoginCredential(username = "a@b.com", password = "pw"))
            assertTrue("${source.id} must reject password login without captcha", err is SourceResult.Error)
        }
    }

    @Test
    fun aliceSwEpubResumesCompletedChaptersFromCheckpoint() = runBlocking {
        context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE).edit()
            .putString("domain", "alicesw2.homes")
            .putLong("timestamp", System.currentTimeMillis())
            .commit()
        val ch1Calls = AtomicInteger(0)
        var failCh2 = true
        val probeClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            if (req.url.host in setOf("alicesw4.homes", "alicesw5.homes", "alicesw6.homes", "www.alicesw.tw")) {
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("<html><title>爱丽丝书屋</title><script>self.__next_f</script></html>".toResponseBody())
                    .build()
            } else {
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(503).message("Unavailable")
                    .body("".toResponseBody()).build()
            }
        }.build()
        val endpoints = AliceSwEndpoints(context, probeClient)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            val body = when (path) {
                "/api/v1/books/777" -> JSONObject().put(
                    "data",
                    JSONObject().put("id", 777).put("book_no", "777001").put("title", "断点测试")
                        .put("author", "作者").put("category_name", "分类")
                ).toString()
                "/api/v1/books/777/chapters" -> JSONObject().put(
                    "data",
                    JSONArray()
                        .put(JSONObject().put("chapter_no", "101").put("title", "第一章").put("sort_order", 1))
                        .put(JSONObject().put("chapter_no", "102").put("title", "第二章").put("sort_order", 2))
                ).toString()
                "/api/v1/chapters/101" -> {
                    ch1Calls.incrementAndGet()
                    JSONObject().put(
                        "data",
                        JSONObject().put("can_read", true).put("content", "<p>第一章断点正文内容，这是一段足够长的中文测试文本。</p>")
                    ).toString()
                }
                "/api/v1/chapters/102", "/read/102" -> {
                    if (failCh2) {
                        throw IOException("temporary drop on ch2")
                    }
                    JSONObject().put(
                        "data",
                        JSONObject().put("can_read", true).put("content", "<p>第二章断点正文内容，这是一段足够长的中文测试文本。</p>")
                    ).toString()
                }
                else -> error("Unexpected request: $path")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        val source = AliceSwSource(context, endpoints, client)
        val url = value(source.getDownloadInfo("777")).url
        val target = File.createTempFile("alicesw-resume", ".epub", context.cacheDir)
        target.delete()
        try {
            try {
                AliceSwEpub.write(source, url, target) { _, _ -> }
                fail("Expected IO failure on chapter 2")
            } catch (_: SourceException.NetworkError) {
            }
            assertEquals(1, ch1Calls.get())
            failCh2 = false
            AliceSwEpub.write(source, url, target) { _, _ -> }
            assertEquals("Chapter 1 saved in checkpoint must not be refetched", 1, ch1Calls.get())
            assertEquals(listOf("第一章", "第二章"), GuestNovelIntegrity.epub(target).titles)
        } finally {
            target.delete()
            GuestNovelCheckpoint.clear(target)
        }
    }

    @Test
    fun copyMangaDetailFormatIsEpubAndIllustrationOnlyVolumeIsAccepted() = runBlocking {
        val parsedDetail = CopyMangaNovelParser.detail(
            JSONObject().put("book", JSONObject().put("name", "轻小说插图集").put("brief", "简介")),
            "illus-book",
            CopyMangaNovelSource.SOURCE_ID
        )
        assertEquals("epub", parsedDetail.format)

        val pngBytes = Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC",
            Base64.DEFAULT
        )
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            if (path.endsWith(".png")) {
                return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(pngBytes.toResponseBody()).build()
            }
            val body = when {
                path == "/api/v3/book/illus-book" -> JSONObject().put("code", 200)
                    .put("results", JSONObject().put("book", JSONObject().put("name", "测试插图轻小说"))).toString()
                path == "/api/v3/book/illus-book/volumes" -> JSONObject().put("code", 200)
                    .put("results", JSONObject().put("list", JSONArray().put(JSONObject().put("id", "v1").put("name", "插图卷")))).toString()
                path == "/api/v3/book/illus-book/volume/v1" -> JSONObject().put("code", 200)
                    .put(
                        "results",
                        JSONObject().put("is_lock", false).put(
                            "volume",
                            JSONObject().put("id", "v1").put("name", "插图卷")
                                .put("txt_addr", "https://cdn.example/v1.txt").put("txt_encoding", "utf-8")
                                .put(
                                    "contents",
                                    JSONArray().put(
                                        JSONObject().put("name", "").put("content_type", 2)
                                            .put("content", "https://cdn.example/art.png")
                                    )
                                )
                        )
                    ).toString()
                path == "/v1.txt" -> ""
                else -> error("Unexpected request: ${req.url}")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        val source = CopyMangaNovelSource(context, client)
        val out = File.createTempFile("copy-illus", ".epub", context.cacheDir)
        try {
            CopyMangaNovelEpub.write(source, value(source.getDownloadInfo("illus-book")).url, out) { _, _ -> }
            ZipFile(out).use { zip ->
                val ch = zip.getInputStream(zip.getEntry("OEBPS/chapter0.xhtml")).bufferedReader().readText()
                assertTrue(ch.contains("<img src=\"Images/0.png\""))
            }
        } finally {
            out.delete()
        }
    }

    @Test
    fun webNovelDetectsFetchingPlaceholderAndExpandsMultiWaveXyuzhaiwuCatalog() = runBlocking {
        assertTrue(hasMissingNovelContent("小说《测试》的最新章节《第十章》内容正在获取中，稍候重试。。。"))

        var biqugeFetchCount = 0
        val biqugeClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val html = if (req.url.encodedPath == "/read/123/456.html") {
                biqugeFetchCount++
                if (biqugeFetchCount == 1) """<article id="article"><p>内容正在获取中，稍候重试。。。</p></article>"""
                else """<article id="article"><p>重试后拿到完整章节正文。</p></article>"""
            } else ""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(html.toResponseBody()).build()
        }.build()
        val biquge = WebNovelSource(context, WebNovelSite.BIQUGE_CO, client = biqugeClient)
        assertEquals("重试后拿到完整章节正文。", value(biquge.getChapterText("/read/123/456.html")))
        assertEquals(2, biqugeFetchCount)

        val xyuClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val html = when (req.url.encodedPath) {
                "/0/42/" -> """<ul class="lb"><li><a href="/0/42/1.html">第一章</a></li></ul>
                    <div class="showpage"><a href="/0/42_2/">2</a></div>"""
                "/0/42_2/" -> """<ul class="lb"><li><a href="/0/42/2.html">第二章</a></li></ul>
                    <div class="showpage"><a href="/0/42_3/">3</a></div>"""
                "/0/42_3/" -> """<ul class="lb"><li><a href="/0/42/3.html">第三章</a></li></ul>"""
                else -> error("Unexpected request: ${req.url}")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(html.toResponseBody()).build()
        }.build()
        val xyuzhaiwu = WebNovelSource(context, WebNovelSite.XYUZHAIWU, client = xyuClient)
        assertEquals(listOf("第一章", "第二章", "第三章"), value(xyuzhaiwu.getChapters("/book/42.html")).map { it.title })
    }

    @Test
    fun fanqieNon200IsRetryableNetworkErrorAndChapterPackedWhitelistIncludesFixedSources() {
        val gateway = FanqieGateway(OkHttpClient())
        val err = assertThrows(SourceException.NetworkError::class.java) {
            gateway.parseParts(JSONObject().put("code", 500).put("message", "busy"))
        }
        assertTrue(DownloadWorker.shouldRetryPublicNovel("fanqie", err, 0))

        for (sourceId in listOf("ixdzs8", "alicesw", "xbookcn", "copymanga_novel")) {
            assertTrue("$sourceId should be in isChapterPackedNovel", DownloadWorker.isChapterPackedNovel(sourceId))
            assertTrue(
                "$sourceId IOException should retry",
                DownloadWorker.shouldRetryPublicNovel(sourceId, IOException("reset"), 0)
            )
        }
    }
}
