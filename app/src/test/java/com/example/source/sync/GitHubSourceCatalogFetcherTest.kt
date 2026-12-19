package com.example.source.sync

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test

class GitHubSourceCatalogFetcherTest {
    @Test fun fixedPublicGetWithoutCredentials() {
        val bytes = "{}".toByteArray()
        val factory = StubCallFactory { response(it, 200, bytes.toResponseBody()) }
        assertArrayEquals(bytes, GitHubSourceCatalogFetcher(factory).fetch())
        val request = factory.calls.single()
        assertEquals(GitHubSourceCatalogFetcher.CATALOG_URL, request.url.toString())
        assertEquals("GET", request.method)
        assertNull(request.header("Authorization"))
        assertNull(request.header("Cookie"))
        assertEquals("no-cache", request.header("Cache-Control"))
    }

    @Test fun rejectsRedirectInsteadOfFetchingLocation() {
        val factory = StubCallFactory {
            response(it, 302).newBuilder().header("Location", "https://example.invalid/target").build()
        }
        val failure = failed { GitHubSourceCatalogFetcher(factory).fetch() }
        assertEquals(302, failure.httpStatus)
        assertEquals(SourceCatalogRejectReason.HTTP_STATUS, failure.reason)
        assertEquals(1, factory.calls.size)
    }

    @Test fun networkCauseRemainsTypedAndCleanMessageContainsNoDetails() {
        listOf(UnknownHostException("do not show"), SocketTimeoutException("do not show")).forEach { error ->
            val failure = failed { GitHubSourceCatalogFetcher(StubCallFactory { throw error }).fetch() }
            assertEquals(SourceCatalogRejectReason.NETWORK, failure.reason)
            assertSame(error, failure.cause)
            assertEquals("NETWORK", failure.message)
        }
    }

    @Test fun overLimitNeverReadsEntireUnknownLengthResponse() {
        val buffer = Buffer().write(ByteArray(SourceCatalogLimits.PAYLOAD + 100))
        val body = object : ResponseBody() {
            override fun contentType() = null
            override fun contentLength() = -1L
            override fun source() = buffer
        }
        val failure = failed { GitHubSourceCatalogFetcher(StubCallFactory { response(it, 200, body) }).fetch() }
        assertEquals(SourceCatalogRejectReason.TOO_LARGE, failure.reason)
        assertEquals(99L, buffer.size)
    }

    @Test fun fallsBackAcrossMirrorsAndStopsImmediatelyOnTooLarge() {
        val bytes = """{"revision":6}""".toByteArray()
        val urls = listOf(
            "https://primary.example/runtime-v5/catalog.json",
            "https://mirror1.example/runtime-v5/catalog.json",
            "https://mirror2.example/runtime-v5/catalog.json",
        )
        val factory = StubCallFactory { req ->
            when (req.url.toString()) {
                urls[0] -> throw UnknownHostException("blocked")
                urls[1] -> response(req, 404)
                else -> response(req, 200, bytes.toResponseBody())
            }
        }
        assertArrayEquals(bytes, GitHubSourceCatalogFetcher(factory, urls).fetch())
        assertEquals(urls, factory.calls.map { it.url.toString() })

        val oversized = StubCallFactory { req ->
            val big = Buffer().write(ByteArray(SourceCatalogLimits.PAYLOAD + 10))
            val body = object : ResponseBody() {
                override fun contentType() = null
                override fun contentLength() = -1L
                override fun source() = big
            }
            response(req, 200, body)
        }
        val failure = failed { GitHubSourceCatalogFetcher(oversized, urls).fetch() }
        assertEquals(SourceCatalogRejectReason.TOO_LARGE, failure.reason)
        assertEquals(1, oversized.calls.size)
    }

    private fun response(request: Request, code: Int, body: ResponseBody = ByteArray(0).toResponseBody()) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture").body(body).build()

    private fun failed(block: () -> Unit): SourceCatalogRejected {
        try { block() } catch (e: SourceCatalogRejected) { return e }
        throw AssertionError("Expected a failed source catalog fetch")
    }

    private class StubCallFactory(private val transaction: (Request) -> Response) : Call.Factory {
        val calls = mutableListOf<Request>()
        override fun newCall(request: Request): Call {
            calls.add(request)
            return object : Call {
                private var executed = false
                private var cancelled = false
                override fun request() = request
                override fun execute(): Response { executed = true; return transaction(request) }
                override fun enqueue(responseCallback: Callback) = throw IOException("Not supported by test")
                override fun cancel() { cancelled = true }
                override fun isExecuted() = executed
                override fun isCanceled() = cancelled
                override fun timeout() = Timeout.NONE
                override fun clone() = newCall(request)
            }
        }
    }
}
