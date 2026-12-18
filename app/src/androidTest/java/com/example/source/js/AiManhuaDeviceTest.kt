package com.example.source.js

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverQuery
import com.example.library.ComicDownloadManager
import com.example.library.ComicDownloadStatus
import com.example.library.ComicAggregateSearch
import com.example.library.SourceSearchCoordinator
import com.example.source.BookSource
import com.example.source.SourceResult
import com.example.source.keyword.KeywordCache
import com.example.source.keyword.KeywordConcept
import com.example.source.keyword.KeywordExpansion
import com.example.source.keyword.KeywordName
import com.example.ui.comic.ComicImagePipeline
import com.example.ui.comic.ComicPageLoader
import com.example.ui.comic.ComicPageRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(AndroidJUnit4::class)
class AiManhuaDeviceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun engine(): JsSourceEngine = JsSourceEngine(
        context.assets.open("venera/_venera_.js").bufferedReader().use { it.readText() },
        context.assets.open("js_extra/aimanhua.js").bufferedReader().use { it.readText() },
        "aimanhua_fixture", context
    )

    /** Real QuickJS/Jsoup and the search, Discover and reader entry points; original offline markup. */
    @Test fun shelfGridSearchCategoriesFeedsAndFreePagesUseOneCanonicalWork() = runBlocking {
        val adapter = context.assets.open("js_extra/aimanhua.js").bufferedReader().use { it.readText() }
        val source = JsComicSource(context, "aimanhua_fixture", "fixture", "1", adapter + "\n" + """
            Network.get = async url => {
                const path = decodeURIComponent(url.replace(/^https:\/\/[^/]+/, ''));
                const card = '<article class="comic-card"><a class="card-image"><img src="/cover.png"></a>' +
                    '<h3><a href="/42.html">纸船</a></h3><p class="byline">作者甲</p><a class="chapter-link">第一话</a></article>';
                const heading = {'/search/纸船':'搜索结果','/search/未收录':'搜索结果','/category':'漫画大全',
                    '/category/tags/都市':'都市','/category/tags/都市/page/2':'都市','/custom/hot':'人气榜','/custom/week':'周读榜','/custom/update':'更新榜'};
                let body = '<script>var Mcpath={};</script>';
                if (heading[path]) {
                    body += '<main class="shelf-main"><h1>'+heading[path]+'</h1>' +
                        '<nav class="genre-filter"><a href="/category/tags/%E9%83%BD%E5%B8%82">都市</a></nav>' +
                        '<div class="shelf-grid">'+(path === '/search/未收录' ? '' : card)+'</div>' +
                        '<p class="empty-results" hidden>没有找到匹配的漫画。</p><a href="/category/tags/都市/page/2">2</a></main>';
                } else if (path === '/') {
                    body += '<section class="spot"><div class="slides"><a class="feature" href="/42.html">' +
                        '<div class="feature-caption"><span class="kicker">编辑推荐</span><h2>纸船</h2></div></a></div></section>';
                } else if (path === '/42.html') {
                    body += '<main data-comic-id="42"><article class="work-intro"><div class="work-cover"><img src="/cover.png"></div>' +
                        '<h1>纸船</h1><p class="credits">作者甲<span>连载中</span><time>2026-12-14</time></p>' +
                        '<div class="synopsis">简介</div></article></main>';
                } else if (path === '/index.php/api/comic/chapter?mid=42') {
                    body = JSON.stringify({code:1,data:[{name:'第一话',link:'/42/1.html',pnum:1},{name:'未开放',link:'/42/2.html',vip:1}]});
                } else if (path === '/42/1.html') {
                    body += '<ul id="comicContain"><li class="comic-page"><img src="https://pages.invalid/one.jpg"></li></ul>';
                } else { throw Error('unexpected path'); }
                return {url,status:200,body};
            };
        """.trimIndent())
        fun <T> value(result: SourceResult<T>): T = when (result) {
            is SourceResult.Success -> result.data
            is SourceResult.Error -> throw AssertionError(result.exception)
        }
        assertTrue(value(source.search("未收录")).isEmpty())
        val book = value(source.search("纸船")).single()
        assertEquals("https://www.alipaypay.com/42.html", book.id)
        val directory = value(source.discoverCatalog(true))
        assertEquals(setOf("编辑推荐", "最新更新", "人气榜", "周读榜"), directory.feeds.map { it.label }.toSet())
        val tag = directory.categories.single { it.label == "都市" }
        val query = DiscoverQuery(DiscoverDimension.UPDATES, "最新")
        for (feed in directory.feeds)
            assertEquals(book.id, value(source.discover(query.copy(feedId = feed.id))).entries.single().book.id)
        val first = value(source.discover(query.copy(categoryId = tag.id)))
        assertTrue(first.hasMore)
        assertEquals(book.id, first.entries.single().book.id)
        assertFalse(value(source.discover(query.copy(categoryId = tag.id, page = 2))).hasMore)
        assertEquals("作者甲", value(source.getDetail(book.id)).author)
        val chapter = value(source.getChapters(book.id)).single()
        assertEquals(listOf("https://pages.invalid/one.jpg"), value(source.getChapterImages(chapter.id)))
    }

    @Test fun searchPreservesSiteOrderAndCountWithoutMixingRecommendationsOrRedirects() = runBlocking {
        val adapter = context.assets.open("js_extra/aimanhua.js").bufferedReader().use { it.readText() }
        val source = JsComicSource(context, "aimanhua", "fixture", "1", adapter + "\n" + """
            Network.get = async url => {
                const path = decodeURIComponent(url.replace(/^https:\/\/[^/]+/, ''));
                const titles = ['異文題目','纸船','无别名甲','作者未公开','第五部'];
                const cards = titles.map((title,i) => '<article class="comic-card"><h3><a href="/'+(42+i)+'.html">'+title+'</a></h3></article>').join('');
                const rec = '<aside><div class="shelf-grid"><article class="comic-card"><h3><a href="/99.html">纸船 推荐</a></h3></article></div></aside>';
                const script = '<script>var Mcpath={};</script>';
                let body = script + '<main class="shelf-main"><h1>搜索结果</h1>';
                if (path === '/search/无收录') {
                    body += '<div class="shelf-grid"></div><p class="empty-results">没有找到匹配的漫画。</p>';
                } else if (path === '/search/空壳') {
                    body += '<div class="shelf-grid"></div>';
                } else if (path === '/search/纸船分页/page/2') {
                    body += '<div class="shelf-grid"><article class="comic-card"><h3><a href="/52.html">第2页结果</a></h3></article></div>';
                } else {
                    body += '<div class="shelf-grid">' + cards + '</div>';
                    if (path === '/search/纸船分页') body += '<nav class="shelf-pagination"><a href="/search/纸船分页/page/2">2</a></nav>';
                }
                return {status:200,url:path.endsWith('/被重定向') ? 'https://mh.iqtao.cn/' : url,body:body+rec+'</main>'};
            };
        """.trimIndent())
        suspend fun books(word: String) = when (val result = source.search(word)) {
            is SourceResult.Success -> result.data
            is SourceResult.Error -> throw AssertionError(result.exception)
        }
        val expected = listOf("異文題目", "纸船", "无别名甲", "作者未公开", "第五部")
        assertEquals(expected, books("纸船").map { it.title })
        assertEquals(expected + "第2页结果", books("纸船分页").map { it.title })
        assertTrue(books("无收录").isEmpty())
        for (word in listOf("空壳", "被重定向")) {
            val result = source.search(word)
            assertTrue(result.toString(), result is SourceResult.Error && result.exception.message!!.contains("本次搜索"))
        }
    }

    @Test fun cachedButianAliasesKeepOfficialMatchesWithoutAddingRecommendations() = runBlocking {
        val typed = "步天歌"
        val english = "Song of The Sky Pacers"
        val romanized = "Bu Tian Ge"
        val other = "Synthetic fourth keyword" // The unseen chip on the device was not identified.
        val knownQueries = listOf(typed, english, romanized, other)
        val mixedTitles = listOf("诺尔的情歌", "浴火重生", "囚笼正传", "错位的霸权", "囚笼之爱", "面纱里的影")
        val directory = File(context.cacheDir, "aimanhua-keyword-fixture-${UUID.randomUUID()}")
        try {
            val keywordCache = KeywordCache(directory)
            val concept = KeywordConcept("fixture:work:sky", listOf(
                KeywordName(typed, "zh"), KeywordName(english, "en"),
                KeywordName(romanized, "romaji"), KeywordName(other, "alias"),
            ), "在线缓存：测试")
            keywordCache.write(typed, listOf(concept), ttlMs = 0)
            val expansion = KeywordExpansion(
                local = { keywordCache.read(it)?.concepts.orEmpty() },
                online = { error("Controlled lookup failure") },
                onlineAllowed = { true },
            )
            val updates = expansion.observe(typed).toList()
            assertEquals(knownQueries.drop(1), updates.flatMap { it.added })
            assertTrue(updates.last().status, updates.last().providers.any { it.outcome == "failed" })

            val adapter = context.assets.open("js_extra/aimanhua.js").bufferedReader().use { it.readText() }
            val bundled = JsComicSource(context, "aimanhua", "fixture", "1", adapter + "\n" + """
                Network.get = async url => {
                    const path = decodeURIComponent(url.replace(/^https:\/\/[^/]+/, ''));
                    const data = {
                        '/search/步天歌': [],
                        '/search/Song of The Sky Pacers': [[11,'诺尔的情歌'], [12,'浴火重生']],
                        '/search/Bu Tian Ge': [[13,'囚笼正传'], [14,'错位的霸权'], [15,'囚笼之爱'], [16,'面纱里的影']],
                        '/search/Synthetic fourth keyword': [],
                    };
                    if (!(path in data)) throw Error('Unexpected route: ' + path);
                    const cards = data[path].map(([id,title]) => '<article class="comic-card"><h3><a href="/'+id+'.html">'+title+'</a></h3></article>');
                    const recommend = '<aside class="recommendations"><article class="comic-card"><h3><a href="/99.html">'+path.substring(8)+' 推荐</a></h3></article></aside>';
                    const body = '<script>var Mcpath={};</script><main class="shelf-main"><h1>搜索结果</h1>'+
                        '<div class="shelf-grid">'+cards.join('')+recommend+'</div><p class="empty-results">没有找到匹配的漫画。</p></main>';
                    return {url, status:200, body};
                };
            """.trimIndent())
            suspend fun route(source: BookSource, query: String): Pair<List<String>, List<String>> {
                val calls = ConcurrentLinkedQueue<String>()
                val runner = ComicAggregateSearch(searches = SourceSearchCoordinator(spacingMs = 0),
                    onDispatched = { _, word -> calls.add(word) })
                var finished: List<String>? = null
                runner.searchExpanded(listOf(source), query, expansion.expand(query)) { group ->
                    if (!group.loading) {
                        assertNull(group.error)
                        finished = group.books.map { it.title }
                    }
                }
                return calls.toList() to checkNotNull(finished)
            }
            assertEquals(knownQueries to mixedTitles, route(bundled, typed))
            assertEquals(listOf(english) to mixedTitles.take(2), route(bundled, english))
            assertEquals(listOf(romanized) to mixedTitles.drop(2), route(bundled, romanized))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun liveSearchSiteResultsSample() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("liveAiManhuaSearch") != "true") return@runBlocking
        val source = JsSourceRepo.loadCached(context, false).single { it.sourceKey == "aimanhua" }
        val output = JSONArray()
        for (word in listOf("魔棒物语", "晴空qzv831924", "败北女角太多了")) {
            val start = android.os.SystemClock.elapsedRealtime()
            val result = kotlinx.coroutines.withTimeoutOrNull(18_000) { source.search(word) }
            val row = JSONObject().put("query", word).put("elapsedMs", android.os.SystemClock.elapsedRealtime()-start)
            when (result) {
                is SourceResult.Success -> row.put("titles", JSONArray(result.data.map { it.title }.take(20)))
                is SourceResult.Error -> row.put("error", result.exception.message)
                null -> row.put("error", "search timeout")
            }
            output.put(row)
            if (result == null || result is SourceResult.Error) break // No alternate search after refusal/failure.
        }
        android.util.Log.i("AndroidSearchProbe", output.toString())
        Unit
    }

    @Test fun imageListExcludesAdsAndRejectsIncompleteChapters() = runBlocking {
        val engine = engine()
        val html = """<img data-src="https://ads.invalid/ad.jpg"><ul id="comicContain"><li><img data-src="//i3.wp.com/manga.iqtao.cn/a.jpg@1080w.avif"></li><li><img data-src="//images.example.com/b.jpg"></li></ul>"""
        val reply = JSONObject(engine.call("src.parseImages(${JSONObject.quote(html)},2)")!!)
        assertTrue(reply.toString(), reply.getBoolean("ok"))
        val images = reply.getJSONObject("data").getJSONArray("images")
        assertEquals(2, images.length())
        assertEquals("http://manga.iqtao.cn/a.jpg@1080w.avif", images.getString(0))
        assertEquals("https://images.example.com/b.jpg", images.getString(1))
        val cached = JSONObject(engine.call("src.comic.onImageLoad('https://i3.wp.com/manga.iqtao.cn/a.jpg@1080w.avif?w=1080')")!!)
        assertEquals("http://manga.iqtao.cn/a.jpg@1080w.avif", cached.getJSONObject("data").getString("url"))
        val unrelated = JSONObject(engine.call("src.comic.onImageLoad('https://images.example.com/b.jpg?w=1080')")!!)
        assertEquals("https://images.example.com/b.jpg?w=1080", unrelated.getJSONObject("data").getString("url"))
        val eagerHtml=html.replace("data-src=", "src=")
        val eager=JSONObject(engine.call("src.parseImages(${JSONObject.quote(eagerHtml)},2)")!!)
        assertTrue(eager.toString(),eager.getBoolean("ok"))
        assertEquals(images.toString(),eager.getJSONObject("data").getJSONArray("images").toString())
        val incomplete = JSONObject(engine.call("src.parseImages(${JSONObject.quote(html)},3)")!!)
        assertFalse(incomplete.toString(), incomplete.getBoolean("ok"))
        assertTrue(incomplete.getString("error").contains("2/3"))
        assertFalse(JSONObject(engine.call("src.parseImages('<ul id=\"comicContain\"></ul>',2)")!!).getBoolean("ok"))
    }

    @Test fun searchUsesWorkLinksAndCatalogPreservesAllEntries() = runBlocking {
        val engine = engine()
        val html = """<a href="/99.html">推荐</a><h1>搜索结果</h1><div class="bookList_3"><div class="item"><p class="title"><a href="/42.html">作品</a></p><img class="cover" src="//i3.wp.com/example.com/cover.png"><p class="tip">作者</p></div></div>"""
        val reply = JSONObject(engine.call("src.parseSearch(${JSONObject.quote(html)})")!!)
        assertTrue(reply.toString(), reply.getBoolean("ok"))
        val comic = reply.getJSONObject("data").getJSONArray("comics").getJSONObject(0)
        assertEquals("https://www.alipaypay.com/42.html", comic.getString("id"))
        assertEquals("作品", comic.getString("title"))
        val rows = JSONArray().apply { repeat(275) { i -> put(JSONObject()
            .put("link", "/42/${i + 1}.html").put("name", "条目$i").put("pnum", 87)
            .put("price", 0).put("vip", 0).put("cion", 0)) } }
        val payload = JSONObject().put("code", 1).put("data", rows).toString()
        val result = JSONObject(engine.call("""
            (async()=>{src.page=async()=>${JSONObject.quote(payload)};const rows=await src.catalog('42');return {count:rows.length,first:rows[0].title,last:rows[274].title};})()
        """.trimIndent())!!)
        assertTrue(result.toString(), result.getBoolean("ok"))
        assertEquals(275, result.getJSONObject("data").getInt("count"))
        assertEquals("条目274", result.getJSONObject("data").getString("last"))
    }

    @Test fun anUnavailableMirrorDoesNotMarkAnAvailableTitleAsRemoved() = runBlocking {
        val engine = engine()
        val result = JSONObject(engine.call("""
            (async()=>{
                Network.get = async url => url.includes('iqtao')
                    ? {status: 200,url:'https://mh.iqtao.cn/err/comic',body:'fixture'}
                    : {status: 200,url,body:'<script>Mcpath={};</script>'};
                return src.page('https://www.alipaypay.com/42.html');
            })()
        """.trimIndent())!!)
        assertTrue(result.toString(), result.getBoolean("ok"))
    }

    @Test fun liveActiveListingsLoadTheirChapterCatalogs() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("liveAiManhua") != "true") return@runBlocking
        val source = JsSourceRepo.loadCached(context, false).single { it.sourceKey == "aimanhua" }
        withTimeout(60_000) {
            for (title in listOf("全职剑修", "这个勇者是金钱至上主义者")) {
                val books = source.search(title)
                assertTrue(books.toString(), books is SourceResult.Success)
                val book = (books as SourceResult.Success).data.first { it.title == title }
                val chapters = source.getChapters(book.id)
                assertTrue(chapters.toString(), chapters is SourceResult.Success && chapters.data.isNotEmpty())
            }
        }
    }

    /** Opt-in live audit: actual production search, reader, WorkManager, Room and offline decoder. */
    @Test fun liveChapter180DownloadsEveryPageAndReadsOffline() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("liveAiManhua") != "true") return@runBlocking
        fun <T> value(result: SourceResult<T>): T = when (result) {
            is SourceResult.Success -> result.data
            is SourceResult.Error -> throw result.exception
        }
        val foreground=androidx.test.core.app.ActivityScenario.launch(com.example.ui.comic.ComicReaderTestActivity::class.java)
        val report = JSONObject().put("source", "aimanhua").put("login", "not_required")
        val file = File(context.filesDir, "aimanhua-live-audit.json")
        try {
            val source = JsSourceRepo.loadCached(context, false).single { it.sourceKey == "aimanhua" }
            assertFalse(source.requiresLogin)
            val books = withTimeout(60_000) { value(source.search("这个勇者是金钱至上主义者")) }
            val book = books.single { it.title == "这个勇者是金钱至上主义者" }
            assertEquals("https://www.alipaypay.com/961857393.html", book.id)
            val chapters = withTimeout(60_000) { value(source.getChapters(book.id)) }
            report.put("searchCount", books.size).put("catalogEntries", chapters.size)
            val chapter = chapters.single { it.title == "鹰眼堡的女妖（四堡篇）" }
            val pages = withTimeout(60_000) { value(source.getChapterImages(chapter.id)) }
            assertTrue("Current browser page list must be complete", pages.size >= 80)
            val headers = source.getChapterImageHeaders(chapter.id, pages)
            val loader = ComicPageLoader(context, com.example.ui.comicImageLoader(context))
            try {
                for (index in listOf(0, 11, pages.size / 2, pages.lastIndex)) {
                    val bitmap = withTimeout(60_000) { loader.load(
                        ComicPageRef.Remote("aimanhua-live:$index", pages[index], headers[pages[index]].orEmpty()),
                        "aimanhua-live:$index", ComicImagePipeline.Geometry(), ComicImagePipeline.Toning()
                    ).bitmap }
                    assertTrue(bitmap.width > 0 && bitmap.height > 0)
                }
            } finally { loader.shutdown() }
            report.put("chapter", chapter.title).put("onlineSamples", 4).put("expectedPages", pages.size)
            val freshBook = book.copy(id = book.id + "#audit-" + java.util.UUID.randomUUID())
            val database = AppDatabase.getDatabase(context)
            val taskId = ComicDownloadManager.taskId(freshBook, chapter.id)
            ComicDownloadManager.start(context.applicationContext as Application, database, freshBook, chapter, source)
            val terminal = withTimeout(600_000) { ComicDownloadManager.tasks.first {
                it[taskId]?.status in setOf(ComicDownloadStatus.SUCCESS, ComicDownloadStatus.FAILED)
            }.getValue(taskId) }
            assertEquals(terminal.error, ComicDownloadStatus.SUCCESS, terminal.status)
            val directory = ComicDownloadManager.directory(context, taskId)
            val localBook = database.bookDao().getBookByFilePath(directory.absolutePath)
                ?: error("Downloaded chapter was not added to the bookshelf")
            val localPages = database.bookDao().getChaptersListForBook(localBook.id)
            assertEquals(pages.size, localPages.size)
            for (page in localPages) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(page.content, bounds)
                assertTrue("Invalid downloaded page: ${page.content}", bounds.outWidth > 0 && bounds.outHeight > 0)
            }
            val offline = ComicPageLoader(context)
            try {
                for (index in listOf(0, 11, pages.size / 2, pages.lastIndex)) {
                    val bitmap = offline.load(ComicPageRef.Local("aimanhua-offline:$index", localPages[index].content),
                        "aimanhua-offline:$index", ComicImagePipeline.Geometry(), ComicImagePipeline.Toning()).bitmap
                    assertTrue(bitmap.width > 0 && bitmap.height > 0)
                }
            } finally { offline.shutdown() }
            report.put("downloadedPages", localPages.size).put("offlineSamples", 4).put("status", "passed")
        } catch (e: Throwable) {
            report.put("status", "failed").put("error", e.message)
            throw e
        } finally { file.writeText(report.toString(2)); foreground.close() }
    }
}
