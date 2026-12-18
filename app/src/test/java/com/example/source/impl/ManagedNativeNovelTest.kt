package com.example.source.impl

import com.example.source.SourceException
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ManagedNativeNovelTest {
    @Test fun strictSourceSpecificRuleTypes() {
        val valid = mapOf("searchPath" to "/search/v2", "searchParam" to "kw", "searchCards" to ".search-results",
            "searchTitle" to "h3 a[href]", "catalog" to ".toc a[href]", "reader" to "#chapter-text")
        val decoded = ManagedNativeNovel.decode("sudugu", valid)
        assertEquals(".toc a[href]", decoded["catalog"])
        assertEquals(decoded, ManagedNativeNovel.decode("sudugu", valid.toList().reversed().toMap()))
        assertThrows(IllegalArgumentException::class.java) { ManagedNativeNovel.decode("ixdzs8", valid) }
        assertThrows(IllegalArgumentException::class.java) { ManagedNativeNovel.decode("zlibrary", valid) }
        assertThrows(IllegalArgumentException::class.java) { ManagedNativeNovel.decode("js_aimanhua", valid) }
        assertThrows(IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("sudugu", mapOf("searchCards" to ".results"))
        }
        for ((key, value) in listOf(
            "searchPath" to "//private.test/api", "searchPath" to "/%2e%2e/api", "searchPath" to "/x/../api",
            "searchPath" to "/api/auth/captcha", "searchPath" to "/api/createBook", "searchPath" to "/foo?q=bar",
            "searchParam" to "accessToken", "searchParam" to "q&page", "catalog" to ".toc :has(a)",
            "catalog" to ".recommend a[href]", "reader" to "body", "reader" to "script.content",
            "searchAuthor" to ".author[attr~=slow-regex]", "searchTitle" to "span.title",
        )) assertThrows("$key $value", IllegalArgumentException::class.java) {
            ManagedNativeNovel.decode("sudugu", mapOf(key to value))
        }
    }

    @Test fun originFieldOnlySupportsThreeGuestSourcesAndCanonicalHttpsDnsNames() {
        val approved = "https://reader.example.org"
        for (sourceId in listOf("sudugu", "biquge_co", "dingdian888")) {
            assertEquals(approved, ManagedNativeNovel.decode(sourceId, mapOf("origin" to approved))["origin"])
        }
        for (sourceId in ManagedNativeNovel.supportedIds - setOf("sudugu", "biquge_co", "dingdian888")) {
            assertThrows(sourceId, IllegalArgumentException::class.java) {
                ManagedNativeNovel.decode(sourceId, mapOf("origin" to approved))
            }
        }
        for (origin in listOf("http://reader.example.org", "$approved/", "$approved:8443", "$approved:443", "$approved?q=1",
            "$approved#hash", "https://user:secret@reader.example.org", "https://127.0.0.1", "https://[::1]",
            "https://local", "https://app.internal", "https://example.invalid", "https://bad..org", "https://reader.example.org.",
            "https://Reader.example.org", "https://_foo.example.org")) {
            assertThrows(origin, IllegalArgumentException::class.java) {
                ManagedNativeNovel.decode("sudugu", mapOf("origin" to origin))
            }
        }
    }

    @Test fun fixedHostRequestIsAnonymousAndDoesNotFollowRedirects() {
        val received = mutableListOf<okhttp3.Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            received += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", "https://unapproved.test/read")
                .body("".toResponseBody("text/html".toMediaType())).build()
        }.build()
        val client = ManagedNativeNovelTransport(setOf("approved.test"), http)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.html("https://unapproved.test/read".toHttpUrl()) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.html("http://approved.test/read".toHttpUrl()) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.html("https://user:secret@approved.test/read".toHttpUrl()) }
        }
        assertThrows(SourceException.NetworkError::class.java) {
            runBlocking { client.html("https://approved.test/search/v2".toHttpUrl(), listOf("q" to "字词")) }
        }
        val request = received.single()
        assertEquals("/search/v2", request.url.encodedPath)
        assertEquals("POST", request.method)
        val form = request.body as FormBody
        assertEquals("q", form.name(0))
        assertEquals("字词", form.value(0))
        assertNull(request.header("Cookie"))
        assertNull(request.header("Authorization"))
    }

    @Test fun managedTransportOnlyAcceptsGloballyRoutedAddressesAndUnrelatedOverridesStayInactive() {
        for (ip in listOf("127.0.0.1", "100.70.1.5", "198.19.1.5", "192.168.1.1", "192.0.2.1", "169.254.169.254",
            "::1", "fd00::1", "64:ff9b::10.0.0.1", "2001:db8::1", "2002:7f00:1::1", "::ffff:10.0.0.1")) {
            assertFalse(ip, isManagedNovelPublicAddress(java.net.InetAddress.getByName(ip)))
        }
        assertTrue(isManagedNovelPublicAddress(java.net.InetAddress.getByName("1.1.1.1")))
        assertTrue(isManagedNovelPublicAddress(java.net.InetAddress.getByName("2606:4700:4700::1111")))
        val rules = ManagedNativeNovel.decode("sudugu", mapOf("detailTitle" to "h1.title"))
        assertNull(rules.forOperation("search"))
        assertEquals(rules, rules.forOperation("detail"))
    }

    @Test fun managedContentCannotSelectHiddenOrGatedMarkup() {
        val rules = ManagedNativeNovel.decode("xbookcn", mapOf("reader" to ".public-chapter"))
        val doc = org.jsoup.Jsoup.parse("<main><article class='public-chapter' style='display:none'>secret</article>" +
            "<article class='public-chapter'><p>visible chapter.</p><p hidden>never displayed</p></article></main>")
        assertEquals("visible chapter.", XbookcnParser.chapterText(doc.html(), rules))
        assertThrows(IllegalArgumentException::class.java) {
            XbookcnParser.chapterText("<div class='age-gate'>Verification</div>" + doc.html(), rules)
        }
        assertThrows(SourceException.ParseError::class.java) {
            XbookcnParser.chapterText("<article class='public-chapter' aria-hidden='true'><p>hidden</p></article>", rules)
        }
    }

    @Test fun scopeCannotAppendRecommendationsOrChangeStoredBookAndChapterIds() {
        val rules = ManagedNativeNovel.decode("xbookcn", mapOf(
            "searchCards" to ".keyword-match", "searchTitle" to "h3 a[href]",
            "catalog" to ".chapter-list a[href]", "reader" to ".public-chapter",
        ))
        val html = "<div class='keyword-match'><h3><a href='/book/abcdef'>Book</a></h3></div>" +
            "<div class='recommendations'><div class='keyword-match'><h3><a href='/book/123abc'>Other</a></h3></div></div>"
        assertEquals(listOf("abcdef"), XbookcnParser.books(html, "xbookcn", rules).map { it.id })
        val toc = "<div class='chapter-list'><a href='/book/abcdef/15'>15</a>" +
            "<a href='/book/123abc/16'>wrong book</a><a hidden href='/book/abcdef/17'>hidden</a></div>"
        assertEquals(listOf("abcdef/15"), XbookcnParser.chapters(toc, "abcdef", rules).map { it.id })
    }
}
