package com.example.source.sync

import android.app.Application
import android.util.JsonReader
import android.util.JsonToken
import com.example.source.ComicSource
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader
import java.net.InetAddress
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class ManagedPublicAdapterTest {
    private val common = """
        "origin":"https://fixture.ciallo.org",
        "search":{"path":"/search","query":"q","rows":".result","link":"a[href]",
                  "title":".title","author":".author","cover":"img"},
        "detail":{"title":"h1","author":".author","description":"#description","cover":"img.cover"}
    """.trimIndent()
    private val catalog = ""","catalog":{"rows":"li.chapter","link":"a[href]"}"""
    private val searchHtml = """
         <html><head><base href="https://untrusted.ciallo.org/"></head><body>
           <article class=result><a href="/book/one?edition=main"><span class=title>Example book</span></a>
             <div class=author>Sample author</div><img src="/cover.jpg">
           </article>
           <article class=result><a href="https://foreign.ciallo.org/item"><span class=title>Outside</span></a></article>
           <article class=result><a href="file:///tmp/item"><span class=title>Local</span></a></article>
           <article class=result><a href="https://user:pass@fixture.ciallo.org/item"><span class=title>Credentials</span></a></article>
           <article class=recommend><a href="/not-a-result">Recommendation</a></article>
         </body></html>
    """.trimIndent()
    private fun parse(raw: String) = JsonReader(StringReader(raw)).use {
        ManagedPublicAdapter.decode(it).also { _ -> assertEquals(JsonToken.END_DOCUMENT, it.peek()) }
    }

    @Test fun newNovelSearchDetailDirectoryAndBodyUseSameOrigin() = runBlocking {
        val requests = mutableListOf<HttpUrl>()
        val spec = parse("{$common$catalog,\"reader\":{\"content\":\"#reader\"}}")
        val source = spec.createSource("repo_novel", "Public novel", "novel") { url ->
            requests += url
            Jsoup.parse(when(url.encodedPath) {
                "/search" -> searchHtml
                "/book/one" -> """
                  <h1>Official title</h1><div id=description>Summary</div>
                  <ol><li class=chapter><a href="/text/1?part=1">First</a></li>
                  <li class=chapter><a href="https://foreign.ciallo.org/next">Outside</a></li>
                  <li class=chapter><a href="/text/1?part=1#fragment">Duplicate</a></li></ol>
                """
                "/text/1" -> """<article id=reader><p>First line</p><p>Second<br>line</p><script>ignored</script><p hidden>Hidden</p></article>"""
                else -> error("Unexpected request")
            }, url.toString())
        } as ComicSource
        assertTrue(source.capabilities.supportOnlineText)
        val item = source.search("多语言 + & 日本語").getOrNull()!!.single()
        assertEquals("多语言 + & 日本語", requests.first().queryParameter("q"))
        assertEquals(1, requests.first().querySize)
        assertEquals("/book/one?edition=main", item.id)
        assertEquals("Example book", item.title)
        assertTrue(item.cover!!.startsWith("https://public-source-media.invalid/"))
        val detail = source.getDetail(item.id).getOrNull()!!
        assertEquals("Official title", detail.title)
        assertEquals("Summary", detail.description)
        val chapter = source.getChapters(item.id).getOrNull()!!.single()
        assertEquals("/text/1?part=1", chapter.id)
        assertEquals("First line\n\nSecond\n\nline", source.getChapterText(chapter.id).getOrNull())
        assertTrue(source.getChapterText("//foreign.ciallo.org/text") is SourceResult.Error)
        assertTrue(source.getDetail("https://fixture.ciallo.org/book/one") is SourceResult.Error)
        assertEquals(listOf("/search","/book/one","/book/one","/text/1"), requests.map { it.encodedPath })
        assertTrue(requests.all { it.host == "fixture.ciallo.org" && it.isHttps })
    }

    @Test fun comicOrderingAndEbookLinksStayInProtectedAssetTransport() = runBlocking {
        val comic = parse("{$common$catalog,\"images\":{\"rows\":\".pages img\"}}")
            .createSource("repo_comic", "Public comic", "comic") { url ->
                Jsoup.parse(when(url.encodedPath) {
                    "/search" -> searchHtml
                    "/book/one" -> """<li class=chapter><a href="/comic/1">Issue 1</a></li>"""
                    "/comic/1" -> """<main class=pages><img data-src="/comic/p1.png" src="/thumbnail.jpg">
                      <img src="http://fixture.ciallo.org/insecure.png">
                      <img src="https://other.ciallo.org/foreign.png"><img src="/comic/p2.jpg"></main>"""
                    else -> error("Unexpected request")
                }, url.toString())
            } as ComicSource
        val work = comic.search("test").getOrNull()!!.single()
        val chapter = comic.getChapters(work.id).getOrNull()!!.single()
        val assets = comic.getChapterImages(chapter.id).getOrNull()!!.map { it.toHttpUrl() }
        assertTrue(comic.capabilities.supportComic)
        assertTrue(assets.all(ManagedPublicTransfer::isRoute))
        assertEquals(listOf("https://fixture.ciallo.org/comic/p1.png","https://fixture.ciallo.org/comic/p2.jpg"),
            assets.map { it.queryParameter("target") })
        val ebook = parse("{$common,\"download\":{\"link\":\"a.epub[href]\",\"format\":\"epub\"}}")
            .createSource("repo_ebook", "Public ebook", "ebook") {
                Jsoup.parse("""<h1>Open Book</h1><a class=epub href="/files/open.epub">EPUB</a>""")
            }
        val file = ebook.getDownloadInfo(work.id).getOrNull()!!
        assertTrue(ebook.capabilities.supportEbook)
        assertEquals("Open Book.epub",file.fileName)
        assertEquals("https://fixture.ciallo.org/files/open.epub",file.url.toHttpUrl().queryParameter("target"))
        assertTrue(file.headers.isEmpty())
    }

    @Test fun strictRuleShapeRejectsUnknownCredentialsDangerousSelectorsAndOrigins() {
        val novel = "{$common$catalog,\"reader\":{\"content\":\"#reader\"}}"
        for (sample in listOf(
            novel.replace("https://fixture.ciallo.org","http://fixture.ciallo.org"),
            novel.replace("https://fixture.ciallo.org","https://fixture.ciallo.org:443"),
            novel.replace("https://fixture.ciallo.org","https://127.0.0.1"),
            novel.replace("https://fixture.ciallo.org","https://fixture.home"),
            novel.replace("\"/search\"","\"//search\""),
            novel.replace("\"/search\"","\"/../test\""),
            novel.replace("\"#reader\"","\"#reader:matches(.*)\""),
            novel.replace("\"#reader\"","\"script#reader\""),
            novel.replace("\"#reader\"","\"#reader,iframe\""),
            novel.replace("\".result\"","\"ul li\""),
            novel.replace("\"#reader\"","\"#reader\",\"content\":\"#other\""),
            novel.replace("\"q\"","\"q\",\"headers\":{\"Cookie\":\"blocked\"}"),
            novel.replace("\"q\"","9"),
        )) assertTrue(sample, runCatching { parse(sample) }.isFailure)
        val adapter = parse(novel)
        assertTrue(runCatching { adapter.requireKind("comic") }.isFailure)
        assertTrue(runCatching { adapter.createSource("sudugu","No replacement","novel") }.isFailure)
    }

    @Test fun mixedDnsAndPrivateRangesFailClosed() {
        val rejected = listOf("0.1.2.3", "10.0.0.1", "127.0.0.1", "100.64.0.1", "169.254.169.254",
            "172.16.1.1", "192.168.2.1", "192.0.2.1", "198.51.100.1", "203.0.113.1",
            "::1", "::ffff:10.0.0.1", "64:ff9b::a00:1", "fe80::1", "fc00::1", "2001:db8::1", "2002:c0a8:1::", "3fff::1")
        for (addr in rejected) assertFalse(addr, ManagedPublicTransfer.addressAllowed(InetAddress.getByName(addr)))
        val publicAddresses = listOf("8.8.8.8", "2001:4860:4860::8888").map(InetAddress::getByName)
        assertTrue(publicAddresses.all(ManagedPublicTransfer::addressAllowed))
        val guarded = ManagedPublicTransfer.newClient(object : Dns {
            override fun lookup(hostname: String) = publicAddresses + InetAddress.getByName("127.0.0.1")
        })
        assertThrows(UnknownHostException::class.java) { guarded.dns.lookup("fixture.ciallo.org") }
        assertEquals(java.net.Proxy.NO_PROXY, guarded.proxy)
        assertFalse(guarded.followRedirects)
        assertFalse(guarded.followSslRedirects)
        assertEquals(okhttp3.CookieJar.NO_COOKIES, guarded.cookieJar)
    }

    @Test fun imageDispatcherAndEbookWorkerDropEveryOriginalCredentialAndRejectRedirects() = runBlocking {
        val observed = mutableListOf<Request>()
        val origin = "https://fixture.ciallo.org/assets/work".toHttpUrl()
        fun server(code: Int, mediaType: String): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            observed += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("fixture")
                .code(code).header("Location","http://169.254.169.254/unsupported")
                .header("Set-Cookie","another=do-not-persist").body("mock-fixture-bytes".toResponseBody(mediaType.toMediaType())).build()
        }.build()
        fun appRequest(url: String) = Request.Builder().url(url).header("Cookie","keep-local")
            .header("Authorization","keep-local").header("Proxy-Authorization","keep-local")
            .header("Referer","https://personal.example.org/").header("Range","bytes=9-").build()
        val imageUrl = ManagedPublicTransfer.imageUrl(origin)
        val outer = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { server(200, "image/png") }).build()
        outer.newCall(appRequest(imageUrl)).execute().use {
            assertEquals(imageUrl,it.request.url.toString())
            assertEquals("mock-fixture-bytes",it.body!!.string())
            assertNull(it.header("Set-Cookie"))
            assertNull(it.header("Location"))
        }
        val epubUrl = ManagedPublicTransfer.bookUrl(origin, "epub")
        ManagedPublicTransfer.executeBook(appRequest(epubUrl), server(200,"application/epub+zip")).use {
            assertEquals(epubUrl,it.request.url.toString())
            assertEquals("mock-fixture-bytes",it.body!!.string())
        }
        assertTrue(runCatching { ManagedPublicTransfer.executeBook(appRequest(epubUrl), server(302,"application/epub+zip")) }.isFailure)
        assertTrue(runCatching { ManagedPublicTransfer.executeBook(appRequest(epubUrl), server(200,"text/html")) }.isFailure)
        assertEquals(4,observed.size)
        for (request in observed) {
            assertEquals(origin,request.url)
            assertEquals("GET",request.method)
            for (privateHeader in listOf("Cookie","Authorization","Proxy-Authorization","Referer","Range"))
                assertNull(request.header(privateHeader))
        }
    }

    @Test fun activeAccessGatesRejectEveryExtractionOperation() = runBlocking {
        val highRisk = listOf(
            """<section id="age-verification"><h1>Confirm your age</h1></section>""",
            """<main data-access-state="login_required"><p>Account required</p></main>""",
            """<div class="reader-paywall"><p>This chapter requires payment</p></div>""",
            """<form id="challenge-form" action="/must-not-submit"><h1>Verify you are human</h1></form>""",
            """<article><h2>本章仅限订阅用户</h2></article>""",
        )
        for ((index, gate) in highRisk.withIndex()) {
            val requests = mutableListOf<HttpUrl>()
            val pages = ManagedPublicDocumentTransport { url ->
                requests += url
                Jsoup.parse(
                    """<main>$gate
                    <section class=result><a href="/book"><span class=title>Not an authorized result</span></a></section>
                    <h1>Work title</h1>
                    <li class=chapter><a href="/chapter">First</a></li>
                    <div id=reader>Not authorized</div>
                    <div class=pages><img src="/cover.jpg"></div>
                    <a class=epub href="/files/work.epub">Download</a></main>""", url.toString()
                )
            }
            val novel = parse("{$common$catalog,\"reader\":{\"content\":\"#reader\"}}")
                .createSource("repo_novel", "New novel", "novel", pages) as ComicSource
            val comic = parse("{$common$catalog,\"images\":{\"rows\":\".pages img\"}}")
                .createSource("repo_comic", "New comic", "comic", pages) as ComicSource
            val ebook = parse("{$common,\"download\":{\"link\":\"a.epub\",\"format\":\"epub\"}}")
                .createSource("repo_ebook", "New ebook", "ebook", pages)
            val responses = listOf(novel.search("keyword"), novel.getDetail("/book"), novel.getChapters("/book"),
                novel.getChapterText("/chapter"), comic.getChapterImages("/chapter"), ebook.getDownloadInfo("/book"))
            assertTrue("Gate $index", responses.all { it is SourceResult.Error })
            assertEquals("Gate $index", listOf("/search", "/book", "/book", "/chapter", "/chapter", "/book"),
                requests.map { it.encodedPath })
        }
    }

    @Test fun hiddenMarkupCannotLeakAndNormalAccountLinkDoesNotGatePublicPage() = runBlocking {
        val spec = parse("{$common$catalog,\"reader\":{\"content\":\"#reader\"}}")
        val novel = spec.createSource("repo_novel", "Public novel", "novel") { url ->
            Jsoup.parse("""
                  <html><head><style>.silent { visibility: hidden !important; }
                     #shadow {display:none;} @media print { #visible {display:none} }
                  </style></head>
                  <body><header><a href="/login">登录</a></header>
                    <div id="age-gate" style="DISPlay : n/**/one !important"><h1>Confirm your age</h1></div>
                    <dialog class=reader-paywall><h1>Subscribers only</h1></dialog>
                    <div class="result" id=shadow><a href="/locked"><span class=title>hidden result</span></a></div>
                    <div class=result><a href="/book"><span class=title>Visible<span aria-hidden="true"> hidden title part</span></span></a></div>
                    <div id=reader><p id=visible>Visible body</p>
                        <p class=silent>hidden by stylesheet</p>
                        <p style="opacity:0% !important">hidden with zero opacity</p>
                        <p style="content-visibility:hidden">hidden content</p>
                        <p inert>hidden inert</p><p hidden>hidden attr</p>
                        <details><p>closed details body</p></details>
                        <div data-content-access=subscription-required>restricted marked content</div>
                        <template><p>template data</p></template>
                    </div>
                  </body></html>
            """, url.toString())
        } as ComicSource
        assertEquals(listOf("Visible"), novel.search("x").getOrNull()!!.map { it.title })
        assertEquals("Visible body", novel.getChapterText("/chapter").getOrNull())
    }

    @Test fun transferBudgetLimitsLengthAndChunkedBodies() {
        val chunked = object : ResponseBody() {
            override fun contentLength() = -1L
            override fun contentType() = null
            override fun source() = Buffer().writeUtf8("1234")
        }
        assertEquals("1234", ManagedPublicTransfer.limit(chunked,4).string())
        assertThrows(java.io.IOException::class.java) { ManagedPublicTransfer.limit(chunked,3).string() }
        assertThrows(java.io.IOException::class.java) { ManagedPublicTransfer.limit("1234".toResponseBody(),3) }
    }

    @Test fun verifiedAiManhuaAttachmentMislabelIsNormalizedOnlyWithJpegMagic() {
        val host = "https://dm.iqtao.cn"
        val path = "/Images/attached/20250314/test.jpg"
        val candidate = host + path
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1)
        val token = requireNotNull(ManagedBundleMedia.image("aimanhua", candidate))
        assertNull(ManagedBundleMedia.image("pufei", candidate))
        assertNull(ManagedBundleMedia.image("aimanhua", "https://dm.iqtao.cn.example.org" + path))

        fun load(target: String, bytes: ByteArray): Response {
            val server = OkHttpClient.Builder().addInterceptor { chain ->
                assertNull(chain.request().header("Cookie"))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(bytes.toResponseBody("images/jpeg".toMediaType())).build()
            }.build()
            val outer = OkHttpClient.Builder().addInterceptor(ManagedPublicTransfer.imageInterceptor { server }).build()
            return outer.newCall(Request.Builder().url(target).header("Cookie", "not-for-public-media").build()).execute()
        }
        load(token, jpeg).use {
            assertEquals("image/jpeg", it.body?.contentType().toString())
            assertEquals("image/jpeg", it.header("Content-Type"))
            assertArrayEquals(jpeg, it.body?.bytes())
        }
        val other = ManagedPublicTransfer.imageUrl("https://fixture.ciallo.org/Images/attached/test.jpg".toHttpUrl())
        val wrongPath = ManagedPublicTransfer.imageUrl("$host/other.jpg".toHttpUrl())
        assertTrue(runCatching { load(other, jpeg).close() }.isFailure)
        assertTrue(runCatching { load(wrongPath, jpeg).close() }.isFailure)
        assertTrue(runCatching { load(token, "<html>not an image</html>".toByteArray()).close() }.isFailure)
    }
}
