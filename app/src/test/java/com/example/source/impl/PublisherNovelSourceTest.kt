package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceResult
import com.example.source.WholeBookNovelSources
import com.example.source.isNovelSource
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder
import java.nio.charset.Charset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublisherNovelSourceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun client(
        html: (HttpUrl) -> String,
    ) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(html(request.url).toResponseBody("text/html; charset=utf-8".toMediaType())).build()
    }.build()

    private fun rawClient(
        handler: (okhttp3.Request) -> Triple<ByteArray, String, String?>,
    ) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val (bytes, contentType, redirectPath) = handler(request)
        val finalRequest = if (redirectPath != null) {
            request.newBuilder().url(request.url.resolve(redirectPath)!!).build()
        } else request
        Response.Builder().request(finalRequest).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(bytes.toResponseBody(contentType.toMediaType())).build()
    }.build()

    private fun pageData(json: String) = """<script id="vite-plugin-ssr_pageContext" type="application/json">
        {"pageContext":{"pageProps":{"pageData":$json}}}</script>"""

    private fun <T> value(result: SourceResult<T>): T = when (result) {
        is SourceResult.Success -> result.data
        is SourceResult.Error -> throw result.exception
    }

    @Test fun qidianSearchAndCatalogHidePaidChapters() = runBlocking {
        val source = QidianNovelSource(context, client { url ->
            when (url.encodedPath) {
                "/search/" -> {
                    assertEquals("黑西游：冒名星君", url.queryParameter("kw"))
                    pageData("""{"bookInfo":{"records":[{"bid":1047363518,"bName":"黑西游：冒名星君",
                        "bAuth":"过水看娇","lastChapterName":"第867章：青牛之威"}]}}""")
                }
                "/book/1047363518/" -> """<meta property="og:novel:book_name" content="黑西游：冒名星君">
                    <meta property="og:novel:latest_chapter_name" content="第867章：青牛之威">
                    <meta property="og:novel:update_time" content="2026-12-06 18:27:57">""" +
                    pageData("""{"bookInfo":{"showWordsCnt":"267.35万"}}""")
                "/book/1047363518/catalog/" -> pageData("""{"bookId":1047363518,"chapterTotalCnt":2,"vs":[
                    {"vN":"正文卷","cs":[{"id":875575002,"sS":1,"cN":"第1章：重生"}]},
                    {"vN":"第一卷","cs":[{"id":945511653,"sS":0,"cN":"第867章：青牛之威"}]}]}""")
                "/chapter/1047363518/875575002/" -> pageData("""{"chapterInfo":{"chapterId":875575002,"price":0}}""") +
                    """<div id="c-875575002"><p>第一段。</p><p>第二段。</p></div>"""
                "/chapter/1047363518/945511653/" -> pageData("""{"chapterInfo":{"chapterId":945511653,"price":15,"isBuy":0}}""") +
                    """<div id="c-945511653"><p>订阅预览。</p></div>"""
                else -> error("Unexpected URL $url")
            }
        })
        assertTrue(source.isNovelSource)
        assertFalse(source.capabilities.supportDownload)
        val book = value(source.search("黑西游：冒名星君")).single()
        assertEquals("过水看娇", book.author)
        assertNull(book.novelInfo?.latestChapter)
        assertEquals(book.id, value(source.search("https://book.qidian.com/info/1047363518/")).single().id)
        assertEquals(book.id, value(source.search("https://m.qidian.com/chapter/1047363518/945511653/")).single().id)
        assertEquals("2026-12-06 18:27:57", value(source.getDetail(book.id)).novelInfo?.updatedAt)
        assertNull(value(source.getDetail(book.id)).novelInfo?.latestChapter)
        val first = value(source.getChapters(book.id)).single()
        assertFalse(first.external)
        assertEquals("第一段。\n\n第二段。", value(source.getChapterText(first.id)))
        assertTrue(source.getChapterText("1047363518/945511653") is SourceResult.Error)
    }

    @Test fun webNovelRejectsLoadingShellButPreservesShortRealChapter() = runBlocking {
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, client { url ->
            when (url.encodedPath) {
                "/42/1.html" -> """<div class="con"><p>『如果章節錯誤，點此舉報』</p>
                    <p>內容加載中......</p></div>"""
                "/42/2.html" -> """<div class="con"><p>全文完。</p></div>"""
                "/42/3.html" -> """<main class="con lock-mask"><p>这是订阅预览。</p></main>"""
                else -> error(url)
            }
        })
        assertTrue(source.getChapterText("/42/1.html") is SourceResult.Error)
        assertEquals("全文完。", value(source.getChapterText("/42/2.html")))
        assertTrue(source.getChapterText("/42/3.html") is SourceResult.Error)
    }

    @Test fun onlyRetainedAdditionalSourcesAreRegisteredAndFullPipelineEnabled() {
        val sources = additionalNovelSources(context)
        assertEquals(listOf("sudugu", "biquge_co", "dingdian888", "xyuzhaiwu"), sources.map { it.id })
        assertEquals(4, WebNovelSite.entries.size)
        for (src in sources) {
            assertTrue("${src.id} must be novel", src.isNovelSource)
            assertTrue("${src.id} must support download", src.capabilities.supportDownload)
            assertTrue("${src.id} must support ebook", src.capabilities.supportEbook)
            assertTrue("${src.id} must support online text", src.capabilities.supportOnlineText)
            assertTrue("${src.id} must be in WholeBookNovelSources", WholeBookNovelSources.contains(src.id))
        }
    }

    @Test fun suduguSubmitsPublicSearchFormAndAcceptsExactDetailRedirect() = runBlocking {
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, rawClient { request ->
            val html = when (request.url.encodedPath) {
                "/modules/article/search.php" -> {
                    // The old GET opens a form instead of finding a book, reproducing the observed break.
                    if (request.method != "POST") return@rawClient Triple(
                        """<form method="post"><input name="searchkey"></form>""".toByteArray(),
                        "text/html; charset=UTF-8", null,
                    )
                    assertNull(request.url.query)
                    assertNull(request.header("Cookie"))
                    val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    val fields = body.split('&').associate {
                        val (key, value) = it.split('=', limit = 2)
                        key to URLDecoder.decode(value, "UTF-8")
                    }
                    assertEquals(mapOf("searchkey" to "纸舟小记", "action" to "login", "searchtype" to "articlename"), fields)
                    """<h1><i>万字</i><a href="/42/#dir">纸舟小记</a></h1>"""
                }
                "/42/" -> """<h1><a href="/42/#dir">纸舟小记</a></h1><ul id="list"><li><a href="/42/6.html">第一章</a></li></ul>"""
                "/42/6.html" -> """<div class="con"><p>这一章是自己写的书源测试。</p></div>"""
                else -> error("Unexpected request")
            }
            Triple(html.toByteArray(), "text/html; charset=UTF-8",
                if (request.url.encodedPath == "/modules/article/search.php") "/42/" else null)
        })
        val book = value(source.search("纸舟小记")).single()
        assertEquals("纸舟小记", book.title)
        assertEquals("/42/", book.id)
        assertEquals(book.title, value(source.getDetail(book.id)).title)
        val chapter = value(source.getChapters(book.id)).single()
        assertEquals("这一章是自己写的书源测试。", value(source.getChapterText(chapter.id)))
    }

    @Test fun suduguSupportsSearchPaginatedCatalogAndPaginatedChapter() = runBlocking {
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, client { url ->
            when (url.encodedPath) {
                "/modules/article/search.php" -> """
                    <div id="fengtui"><div class="item"><div class="itemtxt">
                        <h3><a href="/2157/">没钱上大学的我只能去屠龙了</a></h3>
                        <ul><li>作者：宇宙无敌水哥</li><li>更新：<a href="/2157/4458648.html">第二千二百一十二章 把租金交出来</a></li></ul>
                        <p>简介：卡塞尔之门。</p>
                    </div></div></div>"""
                "/2157/" -> """
                    <div class="itemtxt">
                        <h1><a href="/2157/#dir">没钱上大学的我只能去屠龙了</a></h1>
                        <p><span>连载中</span><span>轻小说</span></p>
                        <a href="/modules/article/authorarticle.php?author=u">作者：宇宙无敌水哥</a>
                        <ul><li><a href="/2157/200.html">第2章 尾声</a></li></ul>
                    </div>
                    <div class="des">简介内容。</div>
                    <div id="list"><ul><li><a href="/2157/100.html">第1章 剑道</a></li></ul></div>
                    <div id="pages"><a href="/2157/2">下一页</a></div>"""
                "/2157/2" -> """<div id="list"><ul><li><a href="/2157/200.html">第2章 尾声</a></li></ul></div>"""
                "/2157/100.html" -> """<div class="con"><p>第一页。</p></div><div class="prenext"><a href="/2157/100_2.html">下一页</a></div>"""
                "/2157/100_2.html" -> """<div class="con"><p>第二页。</p></div><div class="prenext"><a href="/2157/200.html">下一章</a></div>"""
                else -> error("Unexpected $url")
            }
        })
        val hit = value(source.search("没钱上大学的我只能去屠龙了")).single()
        assertEquals("/2157/", hit.id)
        assertEquals("epub", hit.format)
        assertEquals("宇宙无敌水哥", hit.author)
        val detail = value(source.getDetail(hit.id))
        assertEquals("连载中", detail.novelInfo?.status)
        assertEquals("轻小说", detail.novelInfo?.category)
        val chapters = value(source.getChapters(hit.id))
        assertEquals(listOf("/2157/100.html", "/2157/200.html"), chapters.map { it.id })
        assertEquals("第一页。\n\n第二页。", value(source.getChapterText("/2157/100.html")))
        val dl = value(source.getDownloadInfo(hit.id))
        assertEquals("epub", dl.format)
        assertTrue(dl.url.endsWith("#${WebNovelSource.EPUB_MARKER}"))
    }

    @Test fun wholeEpubRetriesOnlyBrokenChapterAndKeepsQueryPagesInOrder() = runBlocking {
        val first = java.util.concurrent.atomic.AtomicInteger()
        val second = java.util.concurrent.atomic.AtomicInteger()
        val source = WebNovelSource(context, WebNovelSite.SUDUGU, client { url ->
            when (url.encodedPath) {
                "/2157/" -> """
                    <div class="itemtxt"><h1><a href="/2157/#dir">分页测试</a></h1></div>
                    <div id="list"><ul><li><a href="/2157/100.html">第1章 开始</a></li>
                    <li><a href="/2157/200.html">第2章 尾声</a></li></ul></div>"""
                "/2157/100.html" -> when {
                    url.queryParameter("page") == "2" -> """
                        <div class="con"><p>接下来的文字应该紧跟第一页出现。</p></div>
                        <a href="/2157/200.html">下一页</a>"""
                    first.incrementAndGet() == 1 -> """<div class="con"><p>本章未完，请点击下一页</p></div>"""
                    else -> """
                        <div class="con"><p>第一段文字应当完整保留下来。<i class="iconfont">&#xe012;</i></p>
                        <p>本章未完，请点击下一页</p></div><a href="?page=2">下一页</a>"""
                }
                "/2157/200.html" -> {
                    second.incrementAndGet()
                    """<div class="con"><p>这是最后一章，不能混入前一个章节的正文。</p></div>"""
                }
                else -> error("Unexpected $url")
            }
        })
        val file = java.io.File.createTempFile("paged", ".epub", context.cacheDir)
        try {
            val download = value(source.getDownloadInfo("/2157/"))
            com.example.download.WebNovelEpub.write(source, download.url, file) { _, _ -> }
            val summary = com.example.download.GuestNovelIntegrity.epub(file)
            assertEquals(listOf("第1章 开始", "第2章 尾声"), summary.titles)
            assertEquals(2, first.get())
            assertEquals(1, second.get())
            java.util.zip.ZipFile(file).use { zip ->
                val html = zip.getInputStream(zip.getEntry("OEBPS/chapter0.xhtml")).bufferedReader().use { it.readText() }
                assertTrue(html.contains("第一段文字") && html.indexOf("接下来") > html.indexOf("第一段文字"))
                assertTrue("最后一章" !in html && "本章未完" !in html && '\uE012' !in html)
            }
        } finally { file.delete() }
    }

    @Test fun biqugeCoParsesSearchCardsCoverLastestMetaAndAllChaptersOnly() = runBlocking {
        val source = WebNovelSource(context, WebNovelSite.BIQUGE_CO, rawClient { req ->
            val path = req.url.encodedPath
            val bodyStr = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            val html = when (path) {
                "/search/" -> {
                    val q = URLDecoder.decode(bodyStr.substringAfter("searchkey=").substringBefore("&"), "UTF-8")
                    if (q == "龙族：艾尔登法环回来的路明非") "<html><body>未找到相关小说</body></html>"
                    else """<ul><li class="searchresult">
                        <div class="img_span"><a href="/book/211642/"><img data-original="https://www.biquge.com.co/images/211642s.jpg" src="/static/shipsay/nocover.jpg"/></a></div>
                        <div>
                            <a href="/book/211642/"><h3>龙族：艾尔登法环回来的路明非</h3></a>
                            <p><i class="fa fa-user-circle-o"> </i>饮水与盐  <span class="s_gray">80 万字  2025-01-01</span></p>
                            <p class="searchresult_p">褪色者路明非。</p>
                            <p><a href="/read/211642/203321937.html">第47章 最终言灵（完结）</a></p>
                        </div>
                    </li></ul>"""
                }
                "/book/211642/" -> """
                    <meta property="og:novel:book_name" content="龙族：艾尔登法环回来的路明非">
                    <meta property="og:novel:author" content="饮水与盐">
                    <meta property="og:novel:lastest_chapter_name" content="第47章 最终言灵（完结）">
                    <ul><li><a href="/read/211642/203321937.html">倒序预览最新章</a></li></ul>
                    <ul id="ul_all_chapters">
                        <li><a href="/read/211642/1.html">第1章 褪色者</a></li>
                        <li><a href="/read/211642/203321937.html">第47章 最终言灵（完结）</a></li>
                    </ul>"""
                "/read/211642/1.html" -> """<article id="article"><p>第一段。</p><p>第二段。</p></article>
                    <a href="/read/211642/203321937.html">下一章</a>"""
                else -> error("Unexpected $path")
            }
            Triple(html.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8", null)
        })
        val hit = value(source.search("龙族：艾尔登法环回来的路明非")).single()
        assertEquals("/book/211642/", hit.id)
        assertEquals("饮水与盐", hit.author)
        assertEquals("https://www.biquge.com.co/images/211642s.jpg", hit.cover)
        val detail = value(source.getDetail(hit.id))
        assertEquals("第47章 最终言灵（完结）", detail.novelInfo?.latestChapter)
        val chapters = value(source.getChapters(hit.id))
        assertEquals(listOf("第1章 褪色者", "第47章 最终言灵（完结）"), chapters.map { it.title })
        assertEquals("第一段。\n\n第二段。", value(source.getChapterText("/read/211642/1.html")))
    }

    @Test fun dingdian888ParsesPostSearchCatalogAndStripsBanner() = runBlocking {
        val source = WebNovelSource(context, WebNovelSite.DINGDIAN888, rawClient { req ->
            val path = req.url.encodedPath
            val html = when (path) {
                "/s.php" -> """<ul class="lastupdate"><li>
                    <span class="lei">[其他类型]</span>
                    <span class="name"><a href="/xiaoshuo/984418/">龙族：我的言灵每周刷新</a></span>
                    <span class="jie"><a href="/zhangjie/984418/3.html">第423章 周轩</a></span>
                    <span class="zuo">知更鸟保护协会</span>
                </li></ul>"""
                "/xiaoshuo/984418/" -> """
                    <meta property="og:novel:book_name" content="龙族：我的言灵每周刷新">
                    <meta property="og:novel:author" content="知更鸟保护协会">
                    <ul class="fen_4">
                        <li><a href="/zhangjie/984418/1.html">第1章 王权</a></li>
                        <li><a href="/zhangjie/984418/3.html">第423章 周轩</a></li>
                    </ul>"""
                "/zhangjie/984418/1.html" -> """
                    <div class="neirong"><div id="txt">
                        一秒记住【顶点小说】 www.dingdian888.com，更新快，无弹窗！<br>
                        第一段正文。<br>第二段正文。
                    </div></div>
                    <a id="pb_next" href="/zhangjie/984418/3.html">下一章</a>"""
                else -> error("Unexpected $path")
            }
            Triple(html.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8", null)
        })
        val hit = value(source.search("龙族：我的言灵每周刷新")).single()
        assertEquals("/xiaoshuo/984418/", hit.id)
        assertEquals("知更鸟保护协会", hit.author)
        assertEquals("其他类型", hit.novelInfo?.category)
        val chapters = value(source.getChapters(hit.id))
        assertEquals(2, chapters.size)
        assertEquals("第一段正文。\n\n第二段正文。", value(source.getChapterText("/zhangjie/984418/1.html")))
    }

    @Test fun xyuzhaiwuEncodesGbkSearchDecodesGb18030AndPaginatesCatalog() = runBlocking {
        val gbk = Charset.forName("GB18030")
        val source = WebNovelSource(context, WebNovelSite.XYUZHAIWU, rawClient { req ->
            val path = req.url.encodedPath
            val bodyStr = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            val html = when (path) {
                "/s.php" -> {
                    assertTrue("Must encode search query in GBK", bodyStr.contains("type=articlename"))
                    val rawS = bodyStr.substringAfter("s=").substringBefore("&")
                    assertEquals("路明非在龙族趋吉避凶", URLDecoder.decode(rawS, "GBK"))
                    """<ul class="fk"><li>
                        <a href="/sort/8_1/">[玄幻小说]</a>
                        <a href="/book/222608.html">路明非在龙族趋吉避凶_青闲清闲</a>
                        <a href="/author/qx">青闲清闲</a>
                    </li></ul>"""
                }
                "/book/222608.html" -> """
                    <img src="https://img.xyuzhaiwu10.com/image/222/222608/222608s.jpg"/>
                    <div class="xx"><ul>
                        <li>路明非在龙族趋吉避凶</li>
                        <li>分类：<a href="/sort/8_1/">玄幻小说</a></li>
                        <li>作者：<a href="/author/qx">青闲清闲</a></li>
                        <li>更新：<a href="/222/222608/2.html">第474章 请演员有序入场</a></li>
                    </ul></div>"""
                "/222/222608/" -> """
                    <ul class="lb">
                        <li><a href="/222/222608/1.html">第1章 通知书</a></li>
                        <li><a>本页章节列表结束！</a></li>
                    </ul>
                    <div class="showpage"><ul><a class="xbk" href="/222/222608_2/">2</a></ul></div>"""
                "/222/222608_2/" -> """
                    <ul class="lb"><li><a href="/222/222608/2.html">第2章 祂的名字</a></li></ul>"""
                "/222/222608/2.html" -> """<div id="nr">祂望向雨夜的东京。</div>"""
                else -> error("Unexpected $path")
            }
            // Emit with charset=gbk header while payload contains GB18030-only '祂'
            Triple(html.toByteArray(gbk), "text/html; charset=gbk", null)
        })
        val hit = value(source.search("路明非在龙族趋吉避凶")).single()
        assertEquals("/book/222608.html", hit.id)
        assertEquals("路明非在龙族趋吉避凶", hit.title)
        assertEquals("青闲清闲", hit.author)
        val detail = value(source.getDetail(hit.id))
        assertEquals("第474章 请演员有序入场", detail.novelInfo?.latestChapter)
        assertEquals("https://img.xyuzhaiwu10.com/image/222/222608/222608s.jpg", detail.cover)
        val chapters = value(source.getChapters(hit.id))
        assertEquals(listOf("/222/222608/1.html", "/222/222608/2.html"), chapters.map { it.id })
        val text = value(source.getChapterText("/222/222608/2.html"))
        assertEquals("祂望向雨夜的东京。", text)
        assertFalse(text.contains('\uFFFD'))
    }

    @Test fun nextPageButtonCanMeanNextChapterOrADisabledLastPage() = runBlocking {
        val calls = mutableListOf<String>()
        val source = WebNovelSource(context, WebNovelSite.DINGDIAN888, client { url ->
            calls += url.encodedPath
            when (url.encodedPath) {
                "/zhangjie/7/123.html" -> """<div id="txt">本章开头</div>
                    <a id="pb_next" href="#">下一页</a><a href="123_2.html">下一页</a>"""
                "/zhangjie/7/123_2.html" -> """<div id="txt">本章结尾</div><a id="pb_next" href="124.html">下一页</a>"""
                else -> error("不应追到下一章")
            }
        })
        assertEquals("本章开头\n\n本章结尾", value(source.getChapterText("/zhangjie/7/123.html")))
        assertEquals(2, calls.size)
    }

    @Test fun hiddenIconsAndSparseGlyphsDoNotRejectReadableChapter() = runBlocking {
        val paragraph = "这是书中可以阅读的普通段落。".repeat(100)
        val source = WebNovelSource(context, WebNovelSite.BIQUGE_CO, client {
            """<article id="article"><span style="display: none">&#57345;&#57346;&#57347;</span>
                <i class="iconfont">&#57344;</i><p>$paragraph&#xfffd;完</p></article>"""
        })
        assertEquals("$paragraph\uFFFD完", value(source.getChapterText("/read/1/2.html")))
    }

    @Test fun loopsSkippedSubpagesPaywallsAndUnreadableGlyphsStillFail() = runBlocking {
        for (markup in listOf(
            """<a href="2_3.html">下一页</a>""", """<a href="2.html">下一页</a>""",
            """<span class="page">1/3页</span><a href="3.html">下一页</a>""",
            """<div class="paywall">登录</div>""", """<p>&#xfffd;&#xfffd;</p>""",
            """<p>&#57344;&#57345;&#57346;</p>"""
        )) {
            val src = WebNovelSource(context, WebNovelSite.BIQUGE_CO, client {
                """<article id="article">正文$markup</article>"""
            })
            assertTrue(markup, src.getChapterText("/read/1/2.html") is SourceResult.Error)
        }
    }

    @Test fun incorrectHttpCharsetIsRecoveredWithoutReplacingValidUnicode() {
        val html = "<article>第二章 大海与远方的回忆</article>"
        val headers = mapOf("Content-Type" to "text/html; charset=UTF-8")
        assertEquals(html, com.example.source.novelHtml(html.toByteArray(Charset.forName("GB18030")), headers))
        assertEquals(html, com.example.source.novelHtml(html.toByteArray(), headers))
    }
}
