package com.example.download

import com.example.source.sync.ManagedPublicTransfer
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class GuestNovelIllustrationTransportTest {
    private val chapter = "https://www.quanben.io/n/fixture/1.html"
    private val endpoint = "https://www.quanben.io/images/fixture.png"
    private val route = ManagedPublicTransfer.imageUrl(endpoint.toHttpUrl())
    private val bytes = byteArrayOf(1,2,3,4)

    private fun reply(req: Request, body: ResponseBody): Response =
        Response.Builder().request(req).code(200).message("fixture").protocol(Protocol.HTTP_1_1).body(body).build()

    @Test fun protectedArtworkBypassesLegacyClientAndNeverBuildsRefererOrCookie() = runBlocking {
        val legacy = OkHttpClient.Builder().addInterceptor { error("Protected token reached legacy transport") }.build()
        var destinationCalls = 0
        val secure = OkHttpClient.Builder().addInterceptor { chain ->
            destinationCalls++
            val request = chain.request()
            assertEquals(endpoint, request.url.toString())
            assertNull(request.header("Referer"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            reply(request, bytes.toResponseBody("image/png".toMediaType()))
        }.build()
        val protectedClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(route, request.url.toString())
            assertEquals("GET", request.method)
            assertNull(request.header("Referer"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            chain.proceed(request)
        }.addInterceptor(ManagedPublicTransfer.imageInterceptor { secure }).build()

        assertArrayEquals(bytes, GuestNovelIllustrationTransport(legacy, protectedClient).read(chapter, route))
        assertEquals(1, destinationCalls)
    }

    @Test fun ordinaryArtworkKeepsTheExistingRefererAndNonManagedClient() = runBlocking {
        val protectedClient = OkHttpClient.Builder().addInterceptor { error("Legacy request entered protected path") }.build()
        var legacyCalls = 0
        val legacy = OkHttpClient.Builder().addInterceptor { chain ->
            legacyCalls++
            val request = chain.request()
            assertEquals(endpoint, request.url.toString())
            assertEquals(chapter, request.header("Referer"))
            assertEquals("Mozilla/5.0", request.header("User-Agent"))
            reply(request, bytes.toResponseBody())
        }.build()

        assertArrayEquals(bytes, GuestNovelIllustrationTransport(legacy, protectedClient).read(chapter, endpoint))
        assertEquals(1, legacyCalls)
    }

    @Test fun copyNovelArtworkHasNoInventedRefererAndDoesNotUseProtectedRoute() = runBlocking {
        val protectedClient = OkHttpClient.Builder().addInterceptor { error("Unexpected protected route") }.build()
        var calls = 0
        val legacy = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val request = chain.request()
            assertEquals(endpoint, request.url.toString())
            assertNull(request.header("Referer"))
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            reply(request, bytes.toResponseBody("image/png".toMediaType()))
        }.build()
        val transport = GuestNovelIllustrationTransport(legacy, protectedClient)
        assertArrayEquals(bytes, transport.readWithoutReferer(endpoint))
        val insecure = runCatching { transport.readWithoutReferer(endpoint.replace("https:", "http:")) }
        assertTrue(insecure.exceptionOrNull() is IllegalArgumentException)
        assertEquals(1, calls)
    }

    @Test fun copyNovelArtworkRejectsRedirectStatusAndNonImageResponse() = runBlocking {
        for ((status, mime) in listOf(302 to "image/png", 200 to "text/html")) {
            val legacy = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).code(status).message("fixture")
                    .protocol(Protocol.HTTP_1_1).addHeader("Location", "https://unused.example.org/")
                    .body(bytes.toResponseBody(mime.toMediaType())).build()
            }.build()
            val result = runCatching { GuestNovelIllustrationTransport(legacy).readWithoutReferer(endpoint) }
            assertTrue(result.isFailure)
        }
    }

    @Test fun protectedArtworkRetainsEpubBudgetAndRejectsWrongMime() = runBlocking {
        for ((type, length) in listOf("image/png" to (17L * 1024 * 1024), "text/html" to 0L)) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val body = object : ResponseBody() {
                    override fun contentType() = type.toMediaType()
                    override fun contentLength() = length
                    override fun source() = Buffer()
                }
                reply(chain.request(), body)
            }.build()
            val legacy = OkHttpClient.Builder().addInterceptor { error("Unexpected legacy client") }.build()
            val error = runCatching { GuestNovelIllustrationTransport(legacy, client).read(chapter, route) }.exceptionOrNull()
            assertTrue("Expected local MIME/size rejection for $type $length: " + error, error is IllegalArgumentException)
        }
    }
}
