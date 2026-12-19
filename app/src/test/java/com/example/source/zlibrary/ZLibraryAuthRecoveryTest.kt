package com.example.source.zlibrary

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import com.example.source.zlibrary.network.ZLibraryHttpClient
import com.example.source.zlibrary.network.ZLibrarySessionManager
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ZLibraryAuthRecoveryTest {
    private lateinit var context: Context
    private var previousCatalog: ManagedSourceCatalog? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        previousCatalog = ManagedSourceCatalogRegistry.current()
    }

    @After
    fun tearDown() {
        ManagedSourceCatalogRegistry.install(previousCatalog ?: ManagedSourceCatalog(emptyList()))
    }

    @Test
    fun eapiLoginSendsRawPasswordSurfacesHttp400ErrorAndSyncsCookiesOnSuccess() = runBlocking {
        val prefs = context.getSharedPreferences("zlib-auth-eapi-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val storage = ZLibraryCredentialStorage(prefs)
        val seenRequests = mutableListOf<Pair<Request, Map<String, String>>>()

        val http = ZLibraryHttpClient(storage, context = context)
        http.replaceOkHttpClient(stubClient { req ->
            val body = req.body as? FormBody
            val fields = buildMap {
                if (body != null) {
                    for (i in 0 until body.size) put(body.name(i), body.value(i))
                }
            }
            seenRequests += req to fields
            if (fields["password"] == "wrong-pass") {
                jsonReply(req, """{"success":0,"error":"Incorrect email or password"}""", code = 400)
            } else {
                // Intentionally omit Set-Cookie headers to verify JSON remix cookie sync.
                jsonReply(
                    req,
                    """{"success":1,"user":{"id":12345,"remix_userkey":"abcde12345"}}""",
                    code = 200
                )
            }
        })

        val eapi = ZLibraryEapiClient(http, storage)

        val failed = eapi.login("reader@example.org", "wrong-pass", "z-lib.sk")
        assertNotNull(failed)
        assertEquals(0, failed!!.optInt("success"))
        assertEquals("Incorrect email or password", failed.optString("error"))
        assertEquals("wrong-pass", seenRequests.last().second["password"])

        val succeeded = eapi.login("reader@example.org", "fixture-password-123", "z-lib.sk")
        assertNotNull(succeeded)
        assertEquals(1, succeeded!!.optInt("success"))
        assertEquals("/eapi/user/login", seenRequests.last().first.url.encodedPath)
        assertEquals("fixture-password-123", seenRequests.last().second["password"])
        assertEquals("reader@example.org", seenRequests.last().second["email"])

        assertTrue(storage.isLoggedIn())
        assertEquals("12345", storage.getUserId())
        assertEquals("abcde12345", storage.getUserKey())
        assertEquals("z-lib.sk", storage.getDomain())
        assertEquals("remix_userid=12345; remix_userkey=abcde12345", storage.getCookies())

        val jarCookies = http.cookieJar.loadForRequest("https://z-lib.sk/s/test".toHttpUrl())
            .associate { it.name to it.value }
        assertEquals("12345", jarCookies["remix_userid"])
        assertEquals("abcde12345", jarCookies["remix_userkey"])
    }

    @Test
    fun loggedInSearchAndDetailBypassManagedMetadataWhileLoggedOutUsesIt() = runBlocking {
        val prefs = context.getSharedPreferences("zlib-auth-routing-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val storage = ZLibraryCredentialStorage(prefs)
        val mainCalls = mutableListOf<String>()
        val managedCalls = mutableListOf<String>()

        val http = ZLibraryHttpClient(storage, context = context)
        http.replaceOkHttpClient(stubClient { req ->
            mainCalls += req.url.toString()
            when {
                req.url.encodedPath.startsWith("/s/") -> htmlReply(
                    req,
                    """
                    <html><body>
                      <z-bookcard href="/book/999/deadbeef/auth-book">
                        <div slot="title">Authenticated Book</div>
                        <div slot="author">Auth Author</div>
                      </z-bookcard>
                    </body></html>
                    """.trimIndent()
                )
                req.url.encodedPath.startsWith("/book/") -> htmlReply(
                    req,
                    """
                    <html><body>
                      <h1 class="book-title">Authenticated Detail Title</h1>
                      <a class="addDownloadedBook" href="/dl/999/deadbeef">Download</a>
                    </body></html>
                    """.trimIndent()
                )
                else -> htmlReply(req, "<html><script src='/js/zlibrary.js'></script></html>")
            }
        })

        val managedClient = stubClient { req ->
            managedCalls += req.url.toString()
            htmlReply(req, "<html>Checking your browser</html>", code = 513)
        }

        val sessionManager = ZLibrarySessionManager(http, storage)
        val source = ZLibrarySource(
            context = context,
            credentialStorage = storage,
            httpClient = http,
            sessionManager = sessionManager,
            managedMetadataClient = managedClient,
            managedSelectedNode = { "z-lib.sk" },
        )
        source.domainResolver.saveToCache("z-lib.sk")

        val rule = ManagedNativeNovel.decode("zlibrary", mapOf("detailTitle" to "h1.book-title"))
        ManagedSourceCatalogRegistry.install(
            ManagedSourceCatalog(
                listOf(
                    ManagedSourceEntry("zlibrary", "ebook", "Z-Library", null, null, nativeNovel = rule, scoped = true)
                )
            )
        )

        // Logged out -> goes through ZLibraryManagedMetadata (513 with browser action).
        val guestSearch = source.search("love") as SourceResult.Error
        val guestError = guestSearch.exception as SourceException.NetworkError
        assertEquals("https://z-lib.sk/s/love", guestError.websiteAction?.officialHttpsUrl)
        assertEquals(1, managedCalls.size)
        assertEquals(0, mainCalls.size)

        val guestDetail = source.getDetail("book/999/deadbeef/auth-book")
        assertTrue(guestDetail is SourceResult.Error)
        assertEquals(2, managedCalls.size)
        assertEquals(0, mainCalls.size)

        // Logged in -> bypasses ZLibraryManagedMetadata for both search and detail.
        storage.saveCredentials(
            userId = "12345",
            userKey = "abcde12345",
            domain = "z-lib.sk",
            cookies = "remix_userid=12345; remix_userkey=abcde12345"
        )
        val authSearch = source.search("love") as SourceResult.Success
        assertEquals(listOf("Authenticated Book"), authSearch.data.map { it.title })
        assertEquals(2, managedCalls.size)
        assertTrue(mainCalls.any { it.contains("/s/love") })

        val authDetail = source.getDetail("book/999/deadbeef/auth-book") as SourceResult.Success
        assertEquals("Authenticated Detail Title", authDetail.data.title)
        assertEquals(2, managedCalls.size)
        assertTrue(mainCalls.any { it.contains("/book/999/deadbeef/auth-book") })
    }

    private fun ZLibraryHttpClient.replaceOkHttpClient(client: OkHttpClient) {
        val field = ZLibraryHttpClient::class.java.getDeclaredField("okHttpClient\$delegate")
        field.isAccessible = true
        field.set(this, lazyOf(client))
    }

    private fun stubClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { handler(it.request()) }.build()

    private fun jsonReply(request: Request, json: String, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("json fixture")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()

    private fun htmlReply(request: Request, html: String, code: Int = 200): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("html fixture")
            .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
            .build()
}
