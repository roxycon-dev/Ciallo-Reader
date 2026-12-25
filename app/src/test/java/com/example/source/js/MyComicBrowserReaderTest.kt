package com.example.source.js

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MyComicBrowserReaderTest {
    @Test fun routeOnlyAllowsSameOriginPublicHtmlReads() {
        assertTrue(MyComicBrowserReader.accepts("mycomic", "GET", "https://mycomic.com/cn/comics?page=2", false))
        for (url in listOf("http://mycomic.com/cn", "https://mycomic.com.evil.invalid/cn", "https://evil.invalid/", "https://user:password@mycomic.com/", "https://mycomic.com:8443/")) {
            assertFalse(url, MyComicBrowserReader.accepts("mycomic", "GET", url, false))
        }
        assertFalse(MyComicBrowserReader.accepts("mycomic", "POST", "https://mycomic.com/cn", false))
        assertFalse(MyComicBrowserReader.accepts("mycomic", "GET", "https://mycomic.com/cn", true))
        assertFalse(MyComicBrowserReader.accepts("another-source", "GET", "https://mycomic.com/cn", false))
    }

    @Test fun verifiedBiliBrowsingOnlyReadsFirstPartyPublicHtml() {
        for (path in listOf("/search/word_1.html", "/filter/SchoolLife/1.html", "/top/weekvisit/1.html",
            "/detail/54.html", "/read/54/1.html")) {
            val url = "https://www.bilimanga.net" + path
            assertTrue(MyComicBrowserReader.accepts("bilimanga", "GET", url, false))
            assertFalse(MyComicBrowserReader.accepts("mycomic", "GET", url, false))
            assertFalse(MyComicBrowserReader.accepts("bilimanga", "GET", url, true))
            assertFalse(MyComicBrowserReader.accepts("bilimanga", "POST", url, false))
        }
        for (url in listOf("https://www.bilimanga.net/account", "http://www.bilimanga.net/search/word_1.html",
            "https://www.bilimanga.net.evil.invalid/search/word_1.html", "https://user@www.bilimanga.net/search/test_1.html")) {
            assertFalse(MyComicBrowserReader.accepts("bilimanga", "GET", url, false))
        }
    }

    @Test fun browserOnlySitesNeverExposeOldIndependentCookieStorage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for ((source, url) in mapOf("mycomic" to "https://mycomic.com/cn/comics",
            "bilimanga" to "https://www.bilimanga.net/search/test_1.html")) {
            val host = android.net.Uri.parse(url).host!!
            JsCookieJar.saveCookiePairs(context, host, listOf("synthetic=old"))
            try {
                assertTrue(JsCookieJar.cookieHeader(context, url).contains("synthetic=old"))
                val handler = JsMessageHandler(context, source)
                val get = mapOf("method" to "cookie", "function" to "get", "url" to url)
                assertEquals("[]", handler.handle(get))
                handler.handle(get + mapOf("function" to "set", "cookies" to "synthetic=new"))
                assertEquals("[]", handler.handle(get))
                assertFalse(JsCookieJar.cookieHeader(context, url).contains("synthetic=new"))
            } finally {
                JsCookieJar.clear(context, host)
            }
        }
    }

    @Test fun biliChallengesDoNotPublishContentsOrExecuteAnything() {
        val url = "https://www.bilimanga.net/search/fixture_1.html"
        val html = "<h1>synthetic</h1><a class='book-layout' href='/detail/54.html'>Public</a>"
        val accepted = JSONObject(MyComicBrowserReader.response(url, "列表", html, 200, "bilimanga"))
        assertEquals(200, accepted.getInt("status"))
        assertEquals(html, accepted.getString("body"))
        for ((status, challenge) in listOf(200 to "<form class='aui-ver-form'>DO_NOT_FORWARD</form>", 403 to html, 429 to html)) {
            val rejected = JSONObject(MyComicBrowserReader.response("$url?token=fixture-secret", "", challenge, status, "bilimanga"))
            assertEquals(if (status == 200) 403 else status, rejected.getInt("status"))
            assertEquals("", rejected.getString("body"))
            assertEquals(url, rejected.getString("url"))
        }
    }

    @Test fun challengeAndHttpErrorsNeverBecomeSuccessfulCatalogueResponses() {
        val url = "https://mycomic.com/cn/comics"
        val challenge = JSONObject(MyComicBrowserReader.response(url, "Just a moment...", "<html>__cf_chl_</html>", 200))
        assertEquals(403, challenge.getInt("status"))
        assertEquals("challenge", challenge.getJSONObject("headers").getString("cf-mitigated"))
        assertEquals(503, JSONObject(MyComicBrowserReader.response(url, "Unavailable", "<html>MYCOMIC error</html>", 503)).getInt("status"))
        assertEquals(502, JSONObject(MyComicBrowserReader.response(url, "", "", 200)).getInt("status"))
        assertEquals(502, JSONObject(MyComicBrowserReader.response(url, "Advertisement", "<html>unrelated</html>", 200)).getInt("status"))
    }

    @Test fun brandedDenialPagesNeverBecomeReadResults() {
        val url = "https://mycomic.com/cn/comics"
        val html = "<html>MYCOMIC <a href='/cn/comics/fixture'>Recommendation</a><form>SITE_SECRET</form></html>"
        for (title in listOf("MYCOMIC | Access Denied", "HTTP 403: Forbidden", "access denied - MYCOMIC")) {
            val result = JSONObject(MyComicBrowserReader.response("$url?session=FIXTURE", title, html, 200))
            assertEquals(title, 403, result.getInt("status"))
            assertEquals(title, "", result.getString("body"))
            assertEquals(title, url, result.getString("url"))
        }
        val legitimate = JSONObject(MyComicBrowserReader.response(url, "Forbidden Forest | MYCOMIC", html, 200))
        assertEquals(200, legitimate.getInt("status"))
    }

    @Test fun publicHtmlRoundTripsQuotedTitlesAndChapterAttributes() {
        val html = "<html><title>MYCOMIC \"作品\"</title><img class=\"page\" data-src=\"https://biccam.com/chapters/1.jpg\"></html>"
        val response = JSONObject(MyComicBrowserReader.response("https://mycomic.com/cn/comics/1/1", "MYCOMIC", html, 200))
        assertEquals(200, response.getInt("status"))
        assertEquals(html, response.getString("body"))
        assertFalse(response.getJSONObject("headers").has("cf-mitigated"))
    }

    @Test fun biliSearchRoutingAndBrowserOnlyLoginCapabilitiesStayConsistent() {
        assertTrue(MyComicBrowserReader.isSearchUrl("bilimanga", "https://www.bilimanga.net/search/%E6%BC%AB%E7%95%AB_1.html"))
        assertFalse(MyComicBrowserReader.isSearchUrl("bilimanga", "https://www.bilimanga.net/top/lastupdate/1.html"))
        assertFalse(MyComicBrowserReader.isSearchUrl("bilimanga", "https://www.bilimanga.net/read/1809/146387.html"))
        assertFalse(MyComicBrowserReader.isSearchUrl("mycomic", "https://mycomic.com/cn/comics?q=test"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        for (key in listOf("bilimanga", "mycomic")) {
            val source = JsComicSource(context, key, key, "1.0.0", "class Dummy extends ComicSource {}", loginRequired = true)
            assertFalse("$key must not gate search behind account login", source.capabilities.searchRequiresLogin)
            assertFalse("$key must not gate download behind account login", source.capabilities.downloadRequiresLogin)
        }
    }
}
