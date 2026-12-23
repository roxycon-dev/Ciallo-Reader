package com.example.source.impl

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.SourceResult
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** An owned public work and mocked statuses. No accounts, requests to a site, or authored chapter text. */
@RunWith(AndroidJUnit4::class)
class AliceSwOfficialMetadataDeviceTest {
    @Test fun refusalsDoNotRetryFollowOrChooseAnotherOrigin() = runBlocking {
        val fixture = TestFixture()
        try {
            val fixtures = listOf(
                Answer(401, """{"error":"Login required"}""") to
                    "爱丽丝书屋要求登录，或登录已过期。请在原站登录后查看。",
                Answer(403, """{"code":"AGE_VERIFICATION_REQUIRED"}""") to
                    "爱丽丝书屋拒绝了请求或要求验证。请在原站按提示操作。",
                Answer(302, "", location = "https://not-the-site.example.org/login") to
                    "爱丽丝书屋要求跳转，应用没有继续请求。请手动打开原站查看。",
                Answer(200, """<html><h1>Verify your age</h1><div class="age-verification"></div></html>""",
                    type = "text/html") to "爱丽丝书屋拒绝了请求或要求验证。请在原站按提示操作。",
                Answer(200, """{"status":"LOGIN_REQUIRED"}""") to
                    "爱丽丝书屋要求登录，或登录已过期。请在原站登录后查看。",
            )
            fixtures.forEach { (answer, message) ->
                fixture.answer = { answer }
                val detail = fixture.one(REFUSED_DETAIL) { fixture.source.getDetail(UNMAPPED_ID) }.failed()
                val directory = fixture.one(REFUSED_CHAPTERS) { fixture.source.getChapters(UNMAPPED_ID) }.failed()
                listOf(detail, directory).forEach { failure ->
                    val network = failure as SourceException.NetworkError
                    assertEquals(tr(message), network.errorMsg)
                    val action = requireNotNull(network.websiteAction)
                    assertEquals(HOME, action.officialHttpsUrl)
                    assertTrue(AliceSwOfficialMetadata.isBrowserDestination(action.officialHttpsUrl))
                    assertFalse(action.officialHttpsUrl.contains("login"))
                }
            }
            assertEquals(fixtures.size * 2, fixture.requests.size)
        } finally { fixture.close() }
    }

    @Test fun ordinaryMetadataRetainsIdsAndDoesNotMisclassify404OrTemporaryFailure() = runBlocking {
        val fixture = TestFixture()
        try {
            val item = fixture.one(DETAIL) { fixture.source.getDetail(ID) }.owned()
            assertEquals(ID, item.id)
            assertEquals("Owned clockwork garden", item.title)
            assertEquals("Original work prepared only for this fixture", item.description)
            assertEquals("https://www.alicesw.homes/local-placeholder.png", item.cover)
            val rows = fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.owned()
            assertEquals(listOf("91111", "91112"), rows.map { it.id })
            assertEquals(listOf("Garden gate", "The morning workshop"), rows.map { it.title })

            fixture.answer = { Answer(403, "") }
            val denied = fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.failed() as SourceException.NetworkError
            assertEquals(HOME + "books/" + PUBLIC_NO, denied.websiteAction?.officialHttpsUrl)
            assertTrue(AliceSwOfficialMetadata.isBrowserDestination(requireNotNull(denied.websiteAction).officialHttpsUrl))

            fixture.answer = { Answer(404, "") }
            assertSame(SourceException.BookNotFound, fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.failed())
            fixture.answer = { Answer(503, "") }
            val unavailable = fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.failed() as SourceException.NetworkError
            assertTrue(unavailable.errorMsg.contains("HTTP 503"))
            assertNull(unavailable.websiteAction)
            fixture.answer = { Answer(200, """{"data":{"unexpected":"structure"}}""") }
            assertTrue(fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.failed() is SourceException.ParseError)
        } finally { fixture.close() }
    }

    @Test fun anExternalActionCannotReuseLocationOrAnUnverifiedBookNumber() {
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes/api/v1/books/123"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes/books/123?verify=1"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes/books/123#anything"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes/books/000"))
        assertTrue(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes/books/000123"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("http://alicesw4.homes/books/123"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://x@alicesw4.homes/books/123"))
        assertFalse(AliceSwOfficialMetadata.isBrowserDestination("https://alicesw4.homes.example.org/"))
        assertEquals(HOME,
            AliceSwOfficialMetadata.origin("https://alicesw-other.example.org/").toString())
        assertEquals("https://alicesw2.homes/",
            AliceSwOfficialMetadata.origin("https://alicesw2.homes").toString())
        val bad = AliceSwOfficialMetadata.failure(AliceSwOfficialMetadata.Barrier.REDIRECT, HOME.toHttpUrl(), "123?gate=1")
        assertEquals(HOME, bad.websiteAction?.officialHttpsUrl)
    }

    @Test fun existingLoginRemainsOnTheSelectedOriginAndStopsOnRefusal() = runBlocking {
        val access = fakeAccess()
        val fixture = TestFixture("alicesw2.homes", mapOf(AliceSwSource.SECRET_ACCESS_TOKEN to access,
            AliceSwSource.SECRET_REFRESH_TOKEN to "owned-refresh"))
        try {
            fixture.expectedAccess = access
            assertEquals(listOf("91111", "91112"),
                fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.owned().map { it.id })
            fixture.answer = { Answer(401, """{"error":"login required"}""") }
            val error = fixture.one(CHAPTERS) { fixture.source.getChapters(ID) }.failed() as SourceException.NetworkError
            assertTrue(error.websiteAction!!.officialHttpsUrl.startsWith("https://alicesw2.homes/"))
            assertEquals(access, fixture.secrets[AliceSwSource.SECRET_ACCESS_TOKEN])
            assertEquals(listOf(CHAPTERS, CHAPTERS), fixture.requests.toList())
        } finally { fixture.close() }
    }

    @Test fun existingRefreshOnlySessionKeepsItsOriginalAccountPath() = runBlocking {
        val access = fakeAccess()
        val fixture = TestFixture("alicesw2.homes", mapOf(AliceSwSource.SECRET_REFRESH_TOKEN to "owned-refresh"))
        try {
            fixture.expectedAccess = access
            fixture.allowExistingRenewal = true
            fixture.answer = { path -> if (path == REFRESH)
                Answer(200, JSONObject().put("data", JSONObject().put("access_token", access)).toString())
                else fixture.metadata(path) }
            assertEquals(2, fixture.source.getChapters(ID).owned().size)
            assertEquals(listOf(REFRESH, CHAPTERS), fixture.requests.toList())
            assertEquals(access, fixture.secrets[AliceSwSource.SECRET_ACCESS_TOKEN])
            assertEquals("owned-refresh", fixture.secrets[AliceSwSource.SECRET_REFRESH_TOKEN])
        } finally { fixture.close() }
    }

    @Test fun chapterGateStopsAtFirstResponse() = runBlocking {
        val fixture = TestFixture("alicesw4.homes")
        try {
            for (reply in listOf(
                Answer(403, """{"code":"BOOK_SOURCE_BLOCKED"}"""),
                Answer(200, """{"code":"BOOK_SOURCE_BLOCKED"}"""),
                Answer(200, """{"code":"BOOK_SOURCE_BLOCKED"}"""),
                Answer(302, "", location = "https://example.org/login"),
                Answer(200, """<div class="login-gate"></div>""", type = "text/html"),
                Answer(200, """{"code":"LOGIN_REQUIRED"}""")
            )) {
                fixture.answer = { reply }
                val failure = fixture.one("/api/v1/chapters/91111") {
                    fixture.source.getChapterText("91111")
                }.failed()
                assertNotNull((failure as SourceException.NetworkError).websiteAction)
            }
        } finally { fixture.close() }
    }

    @Test fun chapterFallbackRequiresMissingApi() = runBlocking {
        val fixture = TestFixture("alicesw4.homes")
        val api = "/api/v1/chapters/91111"
        try {
            fixture.answer = { Answer(200, "malformed") }
            assertTrue(fixture.one(api) { fixture.source.getChapterText("91111") }.failed() is SourceException.ParseError)
            fixture.answer = { Answer(200, """{"data":{"can_read":true,"content":"Morning garden"}}""") }
            assertEquals("Morning garden", fixture.one(api) { fixture.source.getChapterText("91111") }.owned())
            fixture.answer = { path -> if (path == api) Answer(404, "{}")
                else Answer(200, """<article class="page_article">Evening garden</article>""", type = "text/html") }
            assertEquals("Evening garden", fixture.source.getChapterText("91111").owned())
            assertEquals(listOf(api, api, api, "/read/91111"), fixture.requests.toList())
        } finally { fixture.close() }
    }

    private class TestFixture(host: String? = null, initialSecrets: Map<String, String> = emptyMap()) {
        private val app = ApplicationProvider.getApplicationContext<Context>()
        private val prefName = "owned-alice-metadata-" + UUID.randomUUID()
        private val expectedHost = host ?: "www.alicesw.homes"
        private val expectedHome = "https://$expectedHost/"
        private val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                app.getSharedPreferences(prefName, mode)
        }
        init {
            if (host != null) selectOrigin(host)
        }
        fun selectOrigin(host: String) {
            check(context.getSharedPreferences("alicesw_route_cache", Context.MODE_PRIVATE)
                .edit().putString("domain", host).putLong("timestamp", System.currentTimeMillis()).commit())
        }
        val requests = CopyOnWriteArrayList<String>()
        val secrets = java.util.concurrent.ConcurrentHashMap(initialSecrets)
        @Volatile var expectedAccess: String? = null
        @Volatile var allowExistingRenewal = false
        @Volatile var answer: (String) -> Answer = ::metadata
        fun metadata(path: String): Answer = when (path) {
            DETAIL -> Answer(200,
                """{"data":{"id":"$ID","book_no":"$PUBLIC_NO","title":"Owned clockwork garden",
                   "author_name":"A fixture author","synopsis":"Original work prepared only for this fixture",
                   "cover_url":"/local-placeholder.png"}}""")
            CHAPTERS -> Answer(200, """{"data":[
               {"chapter_no":"91112","title":"The morning workshop","sort_order":2},
               {"chapter_no":"91111","title":"Garden gate","sort_order":1}]}""")
            else -> throw AssertionError("Unexpected metadata path")
        }
        private val client = OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build()
        val source = AliceSwSource(context, AliceSwEndpoints(context, client), client, object : AliceSwAuthStore {
            override fun read(key: String): String? = secrets[key]
            override fun write(key: String, value: String) {
                check(allowExistingRenewal) { "Anonymous metadata and a refused metadata GET must not renew" }
                secrets[key] = value
            }
            override fun remove(key: String): Unit = error("A refusal must not remove credentials")
        })

        private fun respond(request: Request): Response {
            val url = request.url
            val path = url.encodedPath
            assertEquals(expectedHost, url.host)
            assertEquals(if (path == REFRESH) "POST" else "GET", request.method)
            assertEquals(expectedHome, request.header("Referer"))
            assertNull(request.header("Cookie"))
            assertNull(url.query)
            assertTrue(path in setOf(DETAIL, CHAPTERS, REFUSED_DETAIL, REFUSED_CHAPTERS, REFRESH, "/api/v1/chapters/91111", "/read/91111"))
            if (path == REFRESH) {
                assertTrue(allowExistingRenewal)
                assertNull(request.header("Authorization"))
                assertEquals(expectedHome.trimEnd('/'), request.header("Origin"))
            } else assertEquals(expectedAccess?.let { "Bearer $it" }, request.header("Authorization"))
            requests += path
            val a = answer(path)
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(a.status)
                .message("Owned fixture response").body(a.body.toResponseBody(a.type.toMediaType()))
                .apply { a.location?.let { header("Location", it) } }.build()
        }

        suspend fun <T> one(path: String, operation: suspend () -> T): T {
            val size = requests.size
            return operation().also { assertEquals(listOf(path), requests.drop(size)) }
        }
        fun close() {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            app.deleteSharedPreferences(prefName)
        }
    }

    private data class Answer(val status: Int, val body: String, val type: String = "application/json", val location: String? = null)

    private companion object {
        const val HOME = "https://www.alicesw.homes/"
        // Deliberately separate synthetic identities: refusal cases never inherit the seen book number.
        const val ID = "978512345001"
        const val PUBLIC_NO = "000734002"
        const val UNMAPPED_ID = "978512345003"
        const val DETAIL = "/api/v1/books/$ID"
        const val CHAPTERS = "$DETAIL/chapters"
        const val REFUSED_DETAIL = "/api/v1/books/$UNMAPPED_ID"
        const val REFUSED_CHAPTERS = "$REFUSED_DETAIL/chapters"
        const val REFRESH = "/api/v1/auth/refresh"

        fun fakeAccess(): String {
            val payload = JSONObject().put("exp", System.currentTimeMillis() / 1000L + 3600L).toString()
            val body = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            return "fixture.$body.synthetic"
        }

        fun SourceResult<*>.failed(): SourceException =
            (this as? SourceResult.Error)?.exception ?: throw AssertionError("Expected a refusal or failure")
        fun <T> SourceResult<T>.owned(): T = when (this) {
            is SourceResult.Success -> data
            is SourceResult.Error -> throw AssertionError("Owned metadata failed", exception)
        }
    }
}
