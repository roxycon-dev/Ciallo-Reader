package com.example.source.impl

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

/** Models the verified public application response, without contacting any external service. */
class SfPublicLatestResponseTest {
    private val url = "https://m.sfacg.com/API/HTML5.ashx?op=latest&index=1&sign=false"
    private val rows = """[{"NovelID":123,"NovelName":"owned%20sample","Tags":["fiction"]}]"""

    private fun transport(body: String, type: String = "text/html; charset=utf-8", code: Int = 200): ManagedNativeNovelTransport {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(url, request.url.toString())
            assertEquals("GET", request.method)
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("Owned fixture")
                .apply {
                    if (code == 302) header("Location", "https://example.org/cannot-follow")
                }
                .body(body.toResponseBody(type.toMediaType())).build()
        }.build()
        return ManagedNativeNovelTransport(setOf("m.sfacg.com"), client)
    }

    @Test fun exactAnonymousEndpointAcceptsStrictArrayWhenMislabeledAsHtml() {
        runBlocking {
            assertEquals(rows, transport(" \n$rows\n").sfPublicLatest(url.toHttpUrl()))
            assertEquals(rows, transport(rows, "application/json").sfPublicLatest(url.toHttpUrl()))
            assertEquals("[]", transport("[]").sfPublicLatest(url.toHttpUrl()))
            assertTrue(runCatching { transport(rows, code = 302).sfPublicLatest(url.toHttpUrl()) }.isFailure)
        }
    }

    @Test fun htmlChallengesAndJavaScriptNeverBecomeSourceData() {
        runBlocking {
            val invalid = listOf(
                "<html><form id='challenge-form'>Verify</form></html>",
                "<script>$rows</script>", "callback($rows);", "$rows<html>Login</html>", "$rows {}",
                "[null]", "[42]", "[{\"NovelID\":1,}]", "[{NovelID:1}]", "[/* comment */{\"NovelID\":1}]",
                """[{"NovelID":1,"NovelID":2}]""",
                """[{"NovelName":"\q"}]""",
                """[{"NovelName":"one
                    two"}]""",
                "[".repeat(30) + "]".repeat(30),
                "[" + (1..1001).joinToString(",") { "{}" } + "]",
            )
            for (response in invalid) {
                assertTrue(response, runCatching { transport(response).sfPublicLatest(url.toHttpUrl()) }.isFailure)
            }
        }
    }

    @Test fun noMimeExceptionForForeignMixedOrArbitraryPaths() {
        runBlocking {
            val invalidUrls = listOf(
                url.replace("m.sfacg.com", "other.sfacg.com"),
                url.replace("https://", "http://"),
                url.replace("m.sfacg.com/", "m.sfacg.com:444/"),
                url.replace("/API/HTML5.ashx", "/fixture/fake.ashx"),
                url.replace("op=latest", "op=another"),
                url.replace("index=1", "index=0"),
                "$url&index=2", "$url&extra=1", "$url#more",
            )
            for (invalid in invalidUrls) assertFalse(invalid, isSfPublicLatestRequest(invalid.toHttpUrl()))
            assertTrue(runCatching { transport(rows).jsonp(url.toHttpUrl()) }.isFailure)
        }
    }
}