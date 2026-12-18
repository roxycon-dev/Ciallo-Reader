package com.example.source.impl

import android.content.Context
import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.UpdatableNovelSource
import com.example.source.hasMissingNovelContent
import com.example.source.sync.ManagedPublicHtml
import com.example.source.sync.ManagedSourceCatalogDecoder
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.nio.charset.Charset
import java.text.Normalizer

internal enum class WebNovelSite(
    val sourceId: String,
    val displayName: String,
    val host: String,
    val bookPath: Regex,
    val chapterPath: Regex,
    val reader: String,
    val searchPath: String,
    val searchParameter: String,
    val searchMethod: SearchMethod = SearchMethod.GET,
    val searchExtraFields: List<Pair<String, String>> = emptyList(),
    val searchCharset: Charset = Charsets.UTF_8,
    val searchCards: String = "",
    val searchTitle: String = "",
    val searchAuthor: String = "",
    val searchLatest: String = "",
    val searchSynopsis: String = "",
    val catalog: String = "",
    val nextChapterPage: String = "a:matchesOwn(^下一页$)[href]",
) {
    SUDUGU(
        sourceId = "sudugu",
        displayName = "速读谷",
        host = "www.sudugu.cc",
        bookPath = Regex("(/\\d+)/"),
        chapterPath = Regex("(/\\d+)/(\\d+)(?:_(\\d+))?\\.html"),
        reader = "div.con",
        searchPath = "modules/article/search.php",
        searchParameter = "searchkey",
        // Match the public search form. GET shows the form or stalls; it does not submit it.
        searchMethod = SearchMethod.POST,
        searchExtraFields = listOf("action" to "login", "searchtype" to "articlename"),
        searchCards = "#fengtui .item",
        searchTitle = "h3 a[href]",
        searchAuthor = ".itemtxt li",
        searchLatest = ".itemtxt li a[href]",
        searchSynopsis = ".itemtxt p",
        catalog = "#list li a[href]",
        nextChapterPage = ".prenext a:matchesOwn(^下一页$)[href]",
    ),
    BIQUGE_CO(
        sourceId = "biquge_co",
        displayName = "笔趣阁",
        host = "www.biquge.com.co",
        bookPath = Regex("(/book/\\d+)/"),
        chapterPath = Regex("/read(/\\d+)/(\\d+)(?:_(\\d+))?\\.html"),
        reader = "article#article, article.content, #article",
        searchPath = "search/",
        searchParameter = "searchkey",
        searchMethod = SearchMethod.POST,
        searchCards = "li.searchresult",
        searchTitle = "a[href*=/book/]:has(h3), h3 a[href]",
        searchAuthor = "p:has(i.fa-user-circle-o)",
        searchLatest = "a[href*=/read/]",
        searchSynopsis = "p.searchresult_p",
        catalog = "#ul_all_chapters a[href]",
    ),
    DINGDIAN888(
        sourceId = "dingdian888",
        displayName = "顶点小说",
        host = "www.dingdian888.com",
        bookPath = Regex("(/xiaoshuo/\\d+)/"),
        chapterPath = Regex("/zhangjie(/\\d+)/(\\d+)(?:_(\\d+))?\\.html"),
        reader = "#txt",
        searchPath = "s.php",
        searchParameter = "s",
        searchMethod = SearchMethod.POST,
        searchExtraFields = listOf("submit" to ""),
        searchCards = "li:has(span.name a[href*=/xiaoshuo/])",
        searchTitle = "span.name a[href]",
        searchAuthor = "span.zuo",
        searchLatest = "span.jie a[href]",
        catalog = ".fen_4 li a[href]",
        nextChapterPage = "#pb_next[href]",
    ),
    XYUZHAIWU(
        sourceId = "xyuzhaiwu",
        displayName = "御宅书屋",
        host = "m.xyuzhaiwu10.com",
        bookPath = Regex("/book/(\\d+)\\.html"),
        chapterPath = Regex("/\\d+/(\\d+)/(\\d+)(?:_(\\d+))?\\.html"),
        reader = "#nr",
        searchPath = "s.php",
        searchParameter = "s",
        searchMethod = SearchMethod.POST,
        searchExtraFields = listOf("type" to "articlename"),
        searchCharset = Charset.forName("GBK"),
        searchCards = ".fk li",
        searchTitle = "a[href*=/book/]",
        catalog = ".lb li a[href]",
    );

    enum class SearchMethod { GET, POST }
}

internal object WebNovelSources {
    val ids: Set<String> = WebNovelSite.entries.map { it.sourceId }.toSet()

    fun create(context: Context, id: String): WebNovelSource? =
        WebNovelSite.entries.firstOrNull { it.sourceId == id }?.let { WebNovelSource(context, it) }

    fun all(context: Context): List<WebNovelSource> =
        WebNovelSite.entries.map { WebNovelSource(context, it) }

    fun homeUrl(id: String): String? =
        WebNovelSite.entries.firstOrNull { it.sourceId == id }?.let { "https://${it.host}/" }
}

internal fun additionalNovelSources(context: Context): List<ComicSource> = WebNovelSources.all(context)

internal class WebNovelSource internal constructor(
    context: Context,
    private val site: WebNovelSite,
    client: OkHttpClient? = null,
    private val managedSelectors: () -> ManagedPublicHtml? = {
        ManagedSourceCatalogRegistry.currentPublicHtml(site.sourceId)
    },
    managedClientForTest: OkHttpClient? = null,
) : PublisherNovelSource(
    context = context,
    id = site.sourceId,
    name = site.displayName,
    home = "https://${site.host}/".toHttpUrl(),
    client = client,
    capabilities = SourceCapabilities(
        supportEbook = true,
        supportOnlineText = true,
        supportDownload = true,
    ),
), UpdatableNovelSource {
    private val managedHttp by lazy { ManagedPublicHtmlClient(site, home, managedClientForTest) }
    private val managedAccessGate = "[data-auth-required=true], [data-age-restricted=true], " +
        "[data-premium=true], input[type=password], input[name=captcha], #challenge-form, " +
        ".cf-turnstile, .h-captcha, .g-recaptcha, .age-gate, .login-gate"

    private fun overrides(): ManagedPublicHtml? =
        if (site.sourceId in ManagedSourceCatalogDecoder.publicHtmlSourceIds) managedSelectors() else null

    private fun visibleForManagedRule(node: Element): Boolean {
        if (node.closest("template, form, [hidden], [aria-hidden=true], [data-gated=true], " +
                ".hidden, .is-hidden, .visually-hidden, .sr-only") != null) return false
        return (sequenceOf(node) + node.parents().asSequence()).none {
            val style = it.attr("style").lowercase().filterNot(Char::isWhitespace)
            "display:none" in style || "visibility:hidden" in style
        }
    }

    private suspend fun managedPage(url: HttpUrl, directory: Boolean): Document = managedHttp.page(url, directory).also {
        require(it.selectFirst(accessGate) == null && it.selectFirst(managedAccessGate) == null) {
            "The source requires verification or authorization"
        }
    }

    private val titlePrefix = Regex("^\\[[^]]+]")
    private val querySeparators = Regex("[：:，,!！?？、]+")
    private val dragonPrefix = Regex("^(?:从)?龙族(?:开始的|之|[：:])?")
    private val pageLabel = Regex("^第[（(]\\s*\\d+\\s*/\\s*\\d+\\s*[)）]页$")
    private val siteBanner = Regex("^(?:一秒记住【[^】]*】.*|\\[笔趣阁信息]:.*)$")
    private val accessGate = ".vip-limit-wrap, .paywall, .lock-mask, [data-paywall=true], [data-need-pay=true], [data-locked=true]"
    private val emptyReaderNotice = Regex(
        """^(?:[『「]?(?:如果章节错误[，, ]*点此举报|如果章節錯誤[，, ]*點此舉報)[』」]?\s*)?""" +
            """(?:内容加载中|內容加載中|正文加载中|正文加載中|加载中|加載中|暂无正文|暫無正文|本章暂无内容|本章暫無內容)[\s.。…！!]*$"""
    )

    override suspend fun search(keyword: String) = result {
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList<SearchBook>()
        val target = folded(query)
        val matches = searchAtSite(query).toMutableList()
        if (matches.any { folded(it.title) == target }) return@result matches.distinctBy { it.id }

        val fallbacks = buildFallbackQueries(query, target)
        for (frag in fallbacks) {
            val extra = searchAtSite(frag)
            val exact = extra.filter { folded(it.title) == target }
            if (exact.isNotEmpty()) {
                return@result (exact + matches).distinctBy { it.id }
            }
            if (matches.isEmpty()) matches += extra
        }
        matches.distinctBy { it.id }
    }

    private fun buildFallbackQueries(query: String, target: String): List<String> {
        val out = linkedSetOf<String>()
        query.split(querySeparators).map(String::trim).maxByOrNull(String::length)
            ?.takeIf { it != query && it.length >= 4 }?.let(out::add)
        if (target.length >= 7) {
            query.replaceFirst(dragonPrefix, "").trim()
                .takeIf { it != query && it.length >= 4 }?.let(out::add)
        }
        return out.toList().take(2)
    }

    private suspend fun searchAtSite(query: String): List<SearchBook> {
        val searchUrl = home.resolve(site.searchPath)!!
        val doc = when (site.searchMethod) {
            WebNovelSite.SearchMethod.GET -> {
                val url = searchUrl.newBuilder().addQueryParameter(site.searchParameter, query).build()
                page(url, allowMissing = true)
            }
            WebNovelSite.SearchMethod.POST -> {
                val fields = listOf(site.searchParameter to query) + site.searchExtraFields
                postPage(searchUrl, fields, charset = site.searchCharset, allowMissing = true)
            }
        }
        bookId(doc.baseUri(), home)?.let { return listOf(detail(it, doc)) }
        val base = doc.baseUri().toHttpUrl()
        return doc.select(site.searchCards).mapNotNull { card ->
            parseSearchCard(card, base)
        }.distinctBy { it.id }
    }

    private fun parseSearchCard(card: Element, base: HttpUrl): SearchBook? {
        if (site == WebNovelSite.XYUZHAIWU) {
            val anchors = card.select("a[href]")
            val titleAnchor = anchors.firstOrNull { bookId(it.attr("href"), base) != null } ?: return null
            val id = bookId(titleAnchor.attr("href"), base) ?: return null
            val title = titleAnchor.text().substringBefore('_').trim().takeIf(String::isNotEmpty) ?: return null
            val titleIdx = anchors.indexOf(titleAnchor)
            val category = anchors.getOrNull(titleIdx - 1)?.text()?.trim()?.removeSurrounding("[", "]")?.takeIf(String::isNotEmpty)
            val authorName = anchors.getOrNull(titleIdx + 1)?.text()?.trim()?.takeIf(String::isNotEmpty)
            return book(
                id, title, authorName, image(card, "img"),
                NovelInfo(category = category, notice = NOTICE_TEXT), format = "epub",
            )
        }
        val titleLink = card.selectFirst(site.searchTitle) ?: return null
        val id = bookId(titleLink.attr("href"), base) ?: return null
        val title = titleLink.text().replaceFirst(titlePrefix, "").trim().takeIf(String::isNotEmpty)
            ?: return null
        val authorText = if (site == WebNovelSite.BIQUGE_CO) {
            card.selectFirst(site.searchAuthor)?.ownText()?.trim()
        } else {
            card.value(site.searchAuthor)
        }
        val category = if (site == WebNovelSite.DINGDIAN888) {
            card.value("span.lei")?.removeSurrounding("[", "]")?.trim()
        } else null
        return book(
            id,
            title,
            author(authorText),
            image(card, "img"),
            NovelInfo(
                synopsis = site.searchSynopsis.takeIf(String::isNotEmpty)?.let { card.value(it) },
                latestChapter = site.searchLatest.takeIf(String::isNotEmpty)?.let { card.value(it) },
                category = category,
                notice = NOTICE_TEXT,
            ),
            format = "epub",
        )
    }

    override suspend fun getShareUrl(bookId: String) = bookUrl(bookId).toString()

    override suspend fun getDetail(bookId: String) = result { detail(bookId, page(bookUrl(bookId))) }

    override suspend fun refreshNovelDetail(bookId: String) = getDetail(bookId)

    private fun detail(bookId: String, doc: Document): SearchBook {
        if (site == WebNovelSite.XYUZHAIWU) {
            val items = doc.select(".xx ul li, .xx li")
            val title = items.firstOrNull()?.text()?.trim()?.takeIf(String::isNotEmpty)
                ?: doc.meta("og:novel:book_name") ?: doc.value("h1")
            fun field(prefix: String): String? {
                val li = items.firstOrNull { it.text().trim().startsWith(prefix) } ?: return null
                return li.selectFirst("a")?.text()?.trim()?.takeIf(String::isNotEmpty)
                    ?: li.text().trim().removePrefix(prefix).removePrefix("：").removePrefix(":").trim().takeIf(String::isNotEmpty)
            }
            val synopsis = doc.value(".jj, .intro, .bookintro, .book-intro")
            return book(
                bookId,
                title,
                author(field("作者")),
                image(doc, "img[src*=image], .cover img, .bookimg img"),
                NovelInfo(
                    synopsis = synopsis,
                    category = field("分类"),
                    latestChapter = field("更新"),
                    notice = NOTICE_TEXT,
                ),
                format = "epub",
            )
        }
        val statusAndCat = if (site == WebNovelSite.SUDUGU) {
            doc.select(".itemtxt p span").map { it.text().trim() }.filter(String::isNotEmpty)
        } else emptyList()
        val latest = doc.meta("og:novel:latest_chapter_name")
            ?: doc.meta("og:novel:lastest_chapter_name")
            ?: doc.value(".itemtxt li a")
        return book(
            bookId,
            doc.meta("og:novel:book_name") ?: doc.value("h1 a") ?: doc.value("h1"),
            author(doc.meta("og:novel:author") ?: doc.meta("og:book:author") ?: doc.value("a[href*=authorarticle]")),
            image(doc, ".bookimg img, .book-cover img, .bookImg img, .book-top img, .item img, .detail_pic img")
                ?: doc.meta("og:image")?.takeUnless { it.count { char -> char == ':' } > 1 },
            NovelInfo(
                synopsis = doc.meta("og:description") ?: doc.value(".des"),
                status = doc.meta("og:novel:status") ?: statusAndCat.getOrNull(0),
                category = doc.meta("og:novel:category") ?: statusAndCat.getOrNull(1),
                latestChapter = latest,
                updatedAt = doc.meta("og:novel:update_time") ?: doc.meta("article:modified_time")
                    ?: doc.value("#dir > span")?.removePrefix("更新时间："),
                notice = NOTICE_TEXT,
            ),
            format = "epub",
        )
    }

    override suspend fun getChapters(bookId: String) = result {
        if (site == WebNovelSite.XYUZHAIWU) {
            return@result xyuzhaiwuChapters(bookId)
        }
        val start = bookUrl(bookId)
        val chapters = linkedMapOf<String, ComicChapter>()
        // A sync during pagination affects the next operation, not this one.
        val managedCatalog = overrides()?.catalog?.takeUnless { it == site.catalog }
        var url = start
        var number = 1
        while (true) {
            val doc = if (managedCatalog == null) page(url) else managedPage(url, directory = true)
            val count = chapters.size
            // Reuse the already validated public response. Never make a second
            // request or fall back after a network/access denial.
            val catalogSelector = managedCatalog?.takeIf { doc.selectFirst(it) != null } ?: site.catalog
            collectCatalogLinks(doc, url, bookId, chapters, catalogSelector, managedCatalog != null)
            require(chapters.size > count) { tr("源站未返回章节目录") }
            number++
            url = nextDirectoryPage(doc, start, number) ?: break
            require(number <= 100) { tr("源站目录页数过多") }
        }
        chapters.values.toList()
    }

    private suspend fun xyuzhaiwuChapters(bookId: String): List<ComicChapter> {
        val num = site.bookPath.matchEntire(bookId)?.groupValues?.get(1)?.toIntOrNull()
            ?: error(tr("小说标识无效"))
        val start = home.resolve("/${num / 1000}/$num/")!!
        val firstDoc = page(start)
        val pages = linkedMapOf(1 to firstDoc)
        val pagePattern = Regex("^/\\d+/${num}_(\\d+)/?$")
        fun discoverUrls(doc: Document): Map<Int, HttpUrl> =
            doc.select(".showpage a[href]").mapNotNull { a ->
                val u = sameSite(start, a.attr("href")) ?: return@mapNotNull null
                val p = pagePattern.matchEntire(u.encodedPath)?.groupValues?.get(1)?.toIntOrNull()
                    ?: return@mapNotNull null
                if (p in 2..200 && p !in pages) p to u else null
            }.toMap()
        val pending = linkedMapOf<Int, HttpUrl>()
        pending.putAll(discoverUrls(firstDoc))
        val gate = Semaphore(4)
        while (pending.isNotEmpty() && pages.size < 200) {
            val batch = pending.entries.map { it.key to it.value }.sortedBy { it.first }.take(200 - pages.size)
            batch.forEach { (p, _) -> pending.remove(p) }
            val fetched = coroutineScope {
                batch.map { (p, u) -> async { gate.withPermit { p to page(u) } } }.awaitAll()
            }
            for ((p, doc) in fetched) {
                pages[p] = doc
                discoverUrls(doc).forEach { (np, nu) -> if (np !in pages) pending.putIfAbsent(np, nu) }
            }
        }

        val chapters = linkedMapOf<String, ComicChapter>()
        pages.keys.sorted().forEach { p ->
            val doc = pages.getValue(p)
            val base = doc.baseUri().toHttpUrl()
            collectCatalogLinks(doc, base, bookId, chapters)
        }
        require(chapters.isNotEmpty()) { tr("源站未返回章节目录") }
        return chapters.values.toList()
    }

    private fun collectCatalogLinks(
        doc: Document,
        base: HttpUrl,
        bookId: String,
        chapters: MutableMap<String, ComicChapter>,
        selector: String = site.catalog,
        enforceVisibility: Boolean = false,
    ) {
        doc.select(selector).forEach { link ->
            if (enforceVisibility && !visibleForManagedRule(link)) return@forEach
            val target = sameSite(base, link.attr("href")) ?: return@forEach
            val chapter = chapterKey(target) ?: return@forEach
            val title = link.text().trim().takeIf(String::isNotEmpty) ?: return@forEach
            if (chapter.book == bookId && chapter.page == 1) {
                require(link.closest(accessGate) == null && link.parent()?.selectFirst(accessGate) == null) {
                    tr("此书含非免费章节，未显示目录")
                }
                chapters.putIfAbsent(
                    target.encodedPath,
                    ComicChapter(target.encodedPath, title, order = chapters.size.toFloat()),
                )
            }
        }
    }

    override suspend fun getChapterText(chapterId: String) = result {
        readChapterParts(chapterId).joinToString("\n\n") { part ->
            when (part) {
                is NovelPart.Text -> part.value
                is NovelPart.Image -> "[插图] ${part.url}"
            }
        }
    }

    internal suspend fun readChapterParts(chapterId: String): List<NovelPart> {
        val firstUrl = sameSite(home, chapterId)?.takeIf { it.encodedPath == chapterId }
            ?: error(tr("章节标识无效"))
        val first = chapterKey(firstUrl)?.takeIf { it.page == 1 } ?: error(tr("章节标识无效"))
        val parts = mutableListOf<NovelPart.Text>()
        val managedReader = overrides()?.reader?.takeUnless { it == site.reader }
        var url = firstUrl
        var number = 1
        while (true) {
            suspend fun fetchChapterPage(): Pair<Document, List<NovelPart.Text>> {
                val doc = if (managedReader == null) page(url) else managedPage(url, directory = false)
                require(chapterKey(doc.baseUri().toHttpUrl()) == first.copy(page = number)) { tr("源站正文与所选章节不匹配") }
                require(doc.selectFirst(accessGate) == null) { tr("此章非公开免费正文") }
                val body = (managedReader?.let { doc.selectFirst(it) } ?: doc.selectFirst(site.reader)) ?: error(tr("源站未返回可读正文"))
                if (managedReader != null) require(visibleForManagedRule(body)) {
                    "The selected public chapter is not visible"
                }
                body.select("script, style, noscript, iframe, .adsbygoogle, .ad, .ads").remove()
                val cleaned = body.clone()
                cleanNovelMarkup(cleaned)
                val pageParts = extractParts(cleaned).filterIsInstance<NovelPart.Text>().filterNot {
                    pageLabel.matches(it.value) || siteBanner.matches(it.value)
                }
                require(pageParts.isNotEmpty()) { tr("源站未返回可读正文") }
                return doc to pageParts
            }
            var (doc, pageParts) = fetchChapterPage()
            var joined = pageParts.joinToString("\n") { it.value }.trim()
            if (joined.contains("内容正在获取中") || joined.contains("內容正在獲取中")) {
                delay(1500)
                val retried = fetchChapterPage()
                doc = retried.first
                pageParts = retried.second
                joined = pageParts.joinToString("\n") { it.value }.trim()
            }
            require(!emptyReaderNotice.matches(joined) && !hasMissingNovelContent(joined)) {
                tr("源站未返回可读正文")
            }
            val next = nextNovelPage(doc, url, firstUrl, number, site.nextChapterPage)
            val paragraphs = pageParts.filterNot { continuationNotice.matches(it.value) }
            require(next != null || paragraphs.size == pageParts.size) { "分页链接不连续，缺少下一页" }
            require(paragraphs.isNotEmpty()) { tr("源站未返回可读正文") }
            parts += paragraphs
            if (next == null) break
            number++
            url = next
        }
        validateParts(parts)
        return parts
    }

    override suspend fun getDownloadInfo(bookId: String) = result {
        val url = bookUrl(bookId)
        val safeName = bookId.trim('/').replace('/', '_').ifBlank { site.sourceId }
        DownloadInfo(
            url = url.newBuilder().fragment(EPUB_MARKER).build().toString(),
            fileName = "$safeName.epub",
            format = "epub",
            referer = home.toString(),
        )
    }

    internal fun bookIdFromDownloadUrl(url: HttpUrl): String {
        require(url.isHttps && url.host == home.host && url.fragment == EPUB_MARKER) {
            tr("小说下载地址无效")
        }
        return url.encodedPath.takeIf(site.bookPath::matches) ?: error(tr("小说标识无效"))
    }

    private fun nextDirectoryPage(doc: Document, start: HttpUrl, number: Int): HttpUrl? {
        if (site != WebNovelSite.SUDUGU) return null
        val link = doc.selectFirst("#pages a:matchesOwn(^下一页$)[href]") ?: return null
        if (link.attr("href") == "#") return null
        val expected = start.resolve(number.toString())
        return sameSite(start, link.attr("href"))?.takeIf { it == expected }
            ?: error(tr("源站目录分页异常"))
    }

    private data class ChapterKey(val book: String, val chapter: String, val page: Int)

    private fun chapterKey(url: HttpUrl): ChapterKey? {
        val (prefix, chapter, subpage) = site.chapterPath.matchEntire(url.encodedPath)?.destructured ?: return null
        val book = when (site) {
            WebNovelSite.BIQUGE_CO -> "/book$prefix/"
            WebNovelSite.DINGDIAN888 -> "/xiaoshuo$prefix/"
            WebNovelSite.XYUZHAIWU -> "/book/$prefix.html"
            WebNovelSite.SUDUGU -> "$prefix/"
        }
        val number = if (subpage.isEmpty()) url.novelPageNumber() ?: 1 else subpage.toIntOrNull() ?: return null
        return ChapterKey(book, chapter, number)
    }

    private fun bookId(href: String, base: HttpUrl): String? =
        sameSite(base, href)?.encodedPath?.takeIf(site.bookPath::matches)

    private fun bookUrl(bookId: String): HttpUrl {
        require(site.bookPath.matches(bookId)) { tr("小说标识无效") }
        return home.resolve(bookId)!!
    }

    private fun sameSite(base: HttpUrl, href: String): HttpUrl? = href.takeIf(String::isNotBlank)
        ?.let(base::resolve)?.takeIf {
            it.isHttps && it.host == home.host && it.port == home.port && it.username.isEmpty() && it.password.isEmpty()
        }
        ?.newBuilder()?.fragment(null)?.build()

    private fun author(raw: String?): String? = raw?.replaceFirst(Regex("^作者\\s*[:：]\\s*"), "")?.trim()

    private fun image(root: Element, selector: String): String? = root.selectFirst(selector)?.let { img ->
        val candidates = listOf("data-original", "data-src", "src")
            .map { attr -> img.absUrl(attr).ifBlank { img.attr(attr) }.trim() }
            .filter(String::isNotBlank)
        candidates.firstOrNull { !it.endsWith("nocover.jpg", ignoreCase = true) }
            ?: candidates.firstOrNull()
    }

    private fun folded(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase().filter(Char::isLetterOrDigit)

    companion object {
        internal const val EPUB_MARKER = "ciallo-web-epub-v1"
        private const val NOTICE_TEXT = "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"
    }
}
