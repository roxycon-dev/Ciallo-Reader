package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import com.example.source.sync.ManagedSourceCatalogDecoder
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagedPublicHtmlWebNovelTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun catalog(index: String = ".catalog-v2 a[href]", reader: String = "#reader-v2") =
        ManagedSourceCatalogDecoder.decode("""[
          {"id":"sudugu","kind":"novel","title":"速读谷","publicHtml":{
            "catalog":"$index","reader":"$reader"
          }}
        ]""")

    private data class Page(val html: String, val status: Int = 200,
                            val next: String? = null, val media: String = "text/html; charset=utf-8")

    private fun client(page: (Request) -> Page): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val result = page(req)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
            .code(result.status).message("fixture")
            .apply { result.next?.let { header("Location", it) } }
            .body(result.html.toResponseBody(result.media.toMediaType())).build()
    }.build()

    @Test fun installRenewsCatalogAndChapterWithoutChangingIdsOrReconstructingAdapter() = runBlocking {
        val calls = mutableListOf<String>()
        val fixture = client { request ->
            assertEquals("GET", request.method)
            assertEquals("www.sudugu.cc", request.url.host)
            assertEquals(null, request.header("Cookie"))
            assertEquals(null, request.header("Authorization"))
            calls += request.url.encodedPath
            when (request.url.encodedPath) {
                "/100/" -> Page("""<div class="catalog-v2">
                    <a href="/100/200.html">Chapter One</a>
                    <a href="/300/999.html">Not this book</a>
                    <a href="https://different.example/100/300.html">Not this site</a>
                    </div>""")
                "/100/200.html" -> Page("""<article id="reader-v2"><p>First page of a whole original story.</p>
                    <p>Second paragraph with ordinary visible text.</p></article>""")
                else -> error("Unexpected request: ${request.url}")
            }
        }
        var active = ManagedSourceCatalogRegistry.current()
        val source = WebNovelSource(context, WebNovelSite.SUDUGU,
            client = fixture, managedSelectors = { active?.publicHtml("sudugu") },
            managedClientForTest = fixture)
        assertEquals("sudugu", source.id)
        assertTrue(source.getChapters("/100/") is SourceResult.Error)
        assertTrue(source.getChapterText("/100/200.html") is SourceResult.Error)

        active = catalog()
        val chapters = source.getChapters("/100/") as SourceResult.Success
        assertEquals(listOf("/100/200.html"), chapters.data.map { it.id })
        val read = source.getChapterText("/100/200.html") as SourceResult.Success
        assertTrue(read.data.contains("First page of a whole original story."))
        assertTrue(read.data.contains("Second paragraph with ordinary visible text."))
        assertEquals(listOf("/100/", "/100/200.html", "/100/", "/100/200.html"), calls)
    }

    @Test fun absoluteResourceOverrideCannotRedirectOrOpenUnknownPaths() = runBlocking {
        val calls = mutableListOf<String>()
        val noFollow = client { request ->
            calls += request.url.encodedPath
            Page("", codeRedirect, "https://different.example/100/200.html")
        }
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = noFollow,
            managedSelectors = { catalog().publicHtml("sudugu") }, managedClientForTest = noFollow)
        assertTrue(source.getChapterText("/100/200.html") is SourceResult.Error)
        assertTrue(source.getChapterText("/account/login") is SourceResult.Error)
        assertEquals(listOf("/100/200.html"), calls)
        val managed = ManagedPublicHtmlClient(WebNovelSite.SUDUGU, "https://www.sudugu.cc/".toHttpUrl(), noFollow)
        assertTrue(runCatching { managed.page("https://www.sudugu.cc:8443/100/200.html".toHttpUrl(), false) }.isFailure)
        assertTrue(runCatching { managed.page("https://www.sudugu.cc/100/200.html?admin=1".toHttpUrl(), false) }.isFailure)
        assertTrue(runCatching { managed.page("https://www.sudugu.cc/100/200.html".toHttpUrl(), true) }.isFailure)
        assertEquals(1, calls.size)
    }

    @Test fun updateDoesNotReadDeniedOrHiddenContents() = runBlocking {
        val paragraphs = "<p>One visible fixture paragraph if the page is authorized.</p>"
        val restrictedMarkup = listOf(
            Page("""<article id="reader-v2">$paragraphs</article>""", 401),
            Page("""<article id="reader-v2">$paragraphs</article>""", 403),
            Page("""<article id="reader-v2">$paragraphs</article>""", media = "application/json"),
            Page("""<title>Access denied</title><article id="reader-v2">$paragraphs</article>"""),
            Page("""<div data-paywall="true"></div><article id="reader-v2">$paragraphs</article>"""),
            Page("""<form><input name="captcha"></form><article id="reader-v2">$paragraphs</article>"""),
            Page("""<form><article id="reader-v2">$paragraphs</article></form>"""),
            Page("""<div hidden><article id="reader-v2">$paragraphs</article></div>"""),
            Page("""<div style="display:none"><article id="reader-v2">$paragraphs</article></div>"""),
        )
        for (page in restrictedMarkup) {
            val fixture = client { page }
            val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = fixture,
                managedSelectors = { catalog().publicHtml("sudugu") }, managedClientForTest = fixture)
            assertTrue(source.getChapterText("/100/200.html") is SourceResult.Error)
        }
    }

    @Test fun twoCompiledSourcesSwitchToOneNewCatalogRevisionWithoutChangingTheirIdentities() = runBlocking {
        val cases = listOf(
            Triple(WebNovelSite.BIQUGE_CO, "/book/42/", "/read/42/77.html"),
            Triple(WebNovelSite.DINGDIAN888, "/xiaoshuo/42/", "/zhangjie/42/77.html"),
        )
        val v1 = ManagedSourceCatalogDecoder.decode("""[
            {"id":"biquge_co","kind":"novel","title":"BIQUGE","publicHtml":{
                "catalog":"#chapters-v1 a[href]","reader":"#content-v1"}},
            {"id":"dingdian888","kind":"novel","title":"DINGDIAN","publicHtml":{
                "catalog":"#chapters-v1 a[href]","reader":"#content-v1"}}
        ]""")
        val v2 = ManagedSourceCatalogDecoder.decode("""[
            {"id":"biquge_co","kind":"novel","title":"BIQUGE","publicHtml":{
                "catalog":"#chapters-v2 a[href]","reader":"#content-v2"}},
            {"id":"dingdian888","kind":"novel","title":"DINGDIAN","publicHtml":{
                "catalog":"#chapters-v2 a[href]","reader":"#content-v2"}}
        ]""")
        assertEquals(2, v1.appliedRuleCount)
        assertEquals(2, v2.appliedRuleCount)
        for ((site, book, chapter) in cases) {
            var active = v1
            val fixture = client { request ->
                assertEquals("GET", request.method)
                assertEquals(site.host, request.url.host)
                assertEquals(null, request.header("Cookie"))
                when (request.url.encodedPath) {
                    book -> Page("""<section id="chapters-v1"><a href="$chapter">Original title</a></section>
                                    <section id="chapters-v2"><a href="$chapter">Corrected title</a></section>""")
                    chapter -> Page("""<article id="content-v1"><p>The old public layout.</p></article>
                                       <article id="content-v2"><p>The new public layout.</p></article>""")
                    else -> error("Unexpected fixture request")
                }
            }
            val source = WebNovelSource(context, site, client = fixture,
                managedSelectors = { active.publicHtml(site.sourceId) }, managedClientForTest = fixture)
            val chapters1 = (source.getChapters(book) as SourceResult.Success).data
            assertEquals(chapter, chapters1.single().id)
            assertEquals("Original title", chapters1.single().title)
            assertEquals("The old public layout.", (source.getChapterText(chapter) as SourceResult.Success).data)
            active = v2
            val chapters2 = (source.getChapters(book) as SourceResult.Success).data
            assertEquals(chapter, chapters2.single().id)
            assertEquals("Corrected title", chapters2.single().title)
            assertEquals("The new public layout.", (source.getChapterText(chapter) as SourceResult.Success).data)
            assertEquals(site.sourceId, source.id)
        }
    }

    @Test fun onlyZeroMatchFallsBackInSamePublicDocument() = runBlocking {
        val requests = mutableListOf<String>()
        val fixture = client { req ->
            requests += req.url.encodedPath
            when (req.url.encodedPath) {
                "/100/" -> Page("""
                    <ul id="list">
                    <li hidden><a href="/100/100.html">Hidden</a></li>
                    <li><a href="/100/200.html">Public</a></li>
                    </ul>
                    """.trimIndent())
                "/100/200.html" -> Page("""<div class="con"><p>The public legacy layout still works.</p></div>""")
                "/100/300.html" -> Page("""
                    <div id="reader-v2" hidden><p>This is not a public layout.</p></div>
                    <div class="con"><p>Do not choose this after a hidden match.</p></div>
                    """.trimIndent())
                "/100/400.html" -> Page("""<div class="con"><p>Do not use this after an HTTP denial.</p></div>""", 403)
                else -> error("Unexpected fixture request")
            }
        }
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, client = fixture,
            managedSelectors = { catalog().publicHtml("sudugu") }, managedClientForTest = fixture)
        val chapters = (source.getChapters("/100/") as SourceResult.Success).data
        assertEquals(listOf("/100/200.html"), chapters.map { it.id })
        val text = (source.getChapterText("/100/200.html") as SourceResult.Success).data
        assertEquals("The public legacy layout still works.", text)
        assertTrue(source.getChapterText("/100/300.html") is SourceResult.Error)
        assertTrue(source.getChapterText("/100/400.html") is SourceResult.Error)
        assertEquals(listOf("/100/", "/100/200.html", "/100/300.html", "/100/400.html"), requests)
    }

    private companion object { const val codeRedirect = 302 }
}
