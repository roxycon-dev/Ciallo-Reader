package com.example.source.impl

import android.content.Context
import com.example.i18n.tr
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverQuery
import com.example.source.SourceResult
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.SourceCapabilities
import com.example.source.UpdatableNovelSource
import com.example.source.hasMissingNovelContent
import com.example.source.sync.ManagedPublicHtml
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedPublicPageGuard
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
    private val nativeProfile: () -> ManagedNativeNovel? = {
        ManagedSourceCatalogRegistry.currentNativeNovel(site.sourceId)
    },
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
    internal val hasNativeDiscovery: Boolean get() = site == WebNovelSite.DINGDIAN888

    private val nativeTestClient = managedClientForTest ?: client
    private val dingdianDiscovery by lazy {
        val mobile = ManagedNativeNovelTransport(setOf(DingdianDiscovery.mobile.host), nativeTestClient)
        DingdianDiscovery(id) { mobile.html(it) }
    }

    private fun repositoryDirectory() = ManagedSourceCatalogRegistry.current()?.discoveryFor(id)

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> {
        if (!hasNativeDiscovery) return super<PublisherNovelSource>.discoverCatalog(resolveDynamic)
        val directory = repositoryDirectory()?.discoverCatalog(resolveDynamic)
        val catalog = (directory as? SourceResult.Success)?.data ?: DiscoverCatalog()
        return SourceResult.Success(dingdianDiscovery.catalog(catalog))
    }

    override suspend fun discover(query: DiscoverQuery) = when {
        !hasNativeDiscovery -> super<PublisherNovelSource>.discover(query)
        !dingdianDiscovery.handles(query) -> when (val response = repositoryDirectory()?.discover(query)
            ?: super<PublisherNovelSource>.discover(query)) {
            is SourceResult.Success -> SourceResult.Success(response.data.copy(
                catalog = dingdianDiscovery.catalog(response.data.catalog ?: DiscoverCatalog()),
            ))
            is SourceResult.Error -> response
        }
        else -> result {
            val catalog = (discoverCatalog() as SourceResult.Success).data
            dingdianDiscovery.discover(query, catalog)
        }
    }

    private val nativeHttp by lazy { ManagedNativeNovelTransport(setOf(site.host), nativeTestClient) }
    private var relocatedTransport: Pair<String, ManagedNativeNovelTransport>? = null
    private val managedHttp by lazy { ManagedPublicHtmlClient(site, home, managedClientForTest) }
    private val managedAccessGate = "[data-auth-required=true], [data-age-restricted=true], " +
        "[data-premium=true], input[type=password], input[name=captcha], #challenge-form, " +
        ".cf-turnstile, .h-captcha, .g-recaptcha, .age-gate, .login-gate"

    private fun overrides(): ManagedPublicHtml? =
        if (site.sourceId in ManagedSourceCatalogDecoder.publicHtmlSourceIds) managedSelectors() else null

    @Synchronized
    private fun clientForOrigin(origin: HttpUrl): ManagedNativeNovelTransport {
        if (origin.host == site.host) return nativeHttp
        return relocatedTransport?.takeIf { it.first == origin.host }?.second
            ?: ManagedNativeNovelTransport(setOf(origin.host), nativeTestClient).also { relocatedTransport = origin.host to it }
    }

    private data class Operation(
        val origin: HttpUrl,
        val rules: ManagedNativeNovel?,
        val strictClient: ManagedNativeNovelTransport?,
        val suduguDevelopment: Boolean,
    )

    private fun operation(vararg changedFields: String): Operation {
        val rules = nativeProfile()?.forOperation("origin", *changedFields)
        val root = rules?.get("origin")?.toHttpUrl() ?: home
        return Operation(root, rules, rules?.let { clientForOrigin(root) },
            site == WebNovelSite.SUDUGU && ManagedSourceCatalogRegistry.permitsDevelopmentSudugu(rules))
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
        val op = operation("search")
        val matches = searchAtSite(query, op).toMutableList()
        if (matches.any { folded(it.title) == target }) return@result matches.distinctBy { it.id }

        val fallbacks = buildFallbackQueries(query, target)
        for (frag in fallbacks) {
            val extra = searchAtSite(frag, op)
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

    private suspend fun searchAtSite(query: String, op: Operation): List<SearchBook> {
        val rules = op.rules
        val searchUrl = op.origin.resolve(rules?.get("searchPath") ?: site.searchPath)!!
        val param = rules?.get("searchParam") ?: site.searchParameter
        require(site.searchExtraFields.none { it.first == param }) { "Duplicate source search parameter" }
        val doc = when (site.searchMethod) {
            WebNovelSite.SearchMethod.GET -> {
                val url = searchUrl.newBuilder().addQueryParameter(param, query).build()
                op.strictClient?.html(url) ?: page(url, allowMissing = true)
            }
            WebNovelSite.SearchMethod.POST -> {
                val fields = listOf(param to query) + site.searchExtraFields
                val strict = op.strictClient
                if (site == WebNovelSite.SUDUGU && strict != null && isSuduguOriginalSearch(searchUrl) &&
                    ManagedSourceCatalogRegistry.permitsDevelopmentSudugu(rules)) {
                    when (val reply = strict.suduguPublicSearch(searchUrl, fields, site.searchCharset)) {
                        is ManagedSuduguSearchResult.ListPage -> reply.document
                        is ManagedSuduguSearchResult.SingleBook -> {
                            val id = bookId(reply.url.toString(), searchUrl, op.origin)
                                ?: throw SourceException.ParseError("Sudugu search did not select a valid book")
                            // One canonical public metadata GET, not a general redirect follow. The normal
                            // strict fetch rejects every further redirect/access challenge, with no legacy retry.
                            val metadata = strict.html(reply.url)
                            val configuredTitle = scopedSuduguTitleSelector(op)
                            val title = if (configuredTitle != null) suduguHeading(metadata, configuredTitle)
                                else metadata.managedValue(rules, "detailTitle") ?: suduguHeading(metadata)
                                    ?: metadata.meta("og:novel:book_name")
                            val hasPublicChapterLink = metadata
                                .select(rules?.get("catalog") ?: site.catalog)
                                .asSequence().filter(::managedNovelVisible)
                                .mapNotNull { sameSite(reply.url, it.attr("href"), op.origin)?.let(::chapterKey) }
                                .any { it.book == id && it.page == 1 }
                            require(!title.isNullOrBlank() && hasPublicChapterLink) {
                                "Sudugu search did not return public book metadata"
                            }
                            return listOf(detail(id, metadata, rules, scopedSuduguTitleSelector(op)))
                        }
                    }
                } else strict?.html(searchUrl, fields, site.searchCharset)
                    ?: postPage(searchUrl, fields, charset = site.searchCharset, allowMissing = true)
            }
        }
        // Jsoup honors HTML <base>; managed requests instead use the transport's known address.
        val base = if (op.strictClient == null) doc.baseUri().toHttpUrl() else searchUrl
        bookId(base.toString(), op.origin, op.origin)?.let { return listOf(detail(it, doc, rules)) }
        val cards = doc.select(rules?.get("searchCards") ?: site.searchCards).asSequence()
        val results = (if (rules == null) cards else cards.filter(::managedNovelVisible).take(500))
            .mapNotNull { card -> parseSearchCard(card, base, op) }.distinctBy { it.id }.toList()
        if (site == WebNovelSite.SUDUGU && op.strictClient != null && isSuduguOriginalSearch(searchUrl) && results.isEmpty()) {
            val heading = doc.selectFirst("#fengtui h2")
            if (heading == null || !managedNovelVisible(heading) ||
                !heading.text().let { it.contains(query, ignoreCase = true) && it.contains("有关的小说") } ||
                doc.selectFirst("#fengtui h3 a[href]") != null) {
                throw SourceException.ParseError(tr("速读谷未返回可识别的搜索结果"))
            }
        }
        return results
    }

    private fun parseSearchCard(card: Element, base: HttpUrl, op: Operation): SearchBook? {
        val rules = op.rules
        if (site == WebNovelSite.XYUZHAIWU && rules?.get("searchTitle") == null) {
            val anchors = card.select("a[href]")
            val titleAnchor = anchors.firstOrNull { bookId(it.attr("href"), base, op.origin) != null } ?: return null
            val id = bookId(titleAnchor.attr("href"), base, op.origin) ?: return null
            val title = titleAnchor.text().substringBefore('_').trim().takeIf(String::isNotEmpty) ?: return null
            val titleIdx = anchors.indexOf(titleAnchor)
            val category = anchors.getOrNull(titleIdx - 1)?.text()?.trim()?.removeSurrounding("[", "]")?.takeIf(String::isNotEmpty)
            val authorName = anchors.getOrNull(titleIdx + 1)?.text()?.trim()?.takeIf(String::isNotEmpty)
            return book(
                id, title, card.managedValue(rules, "searchAuthor") ?: authorName,
                if (rules == null) image(card, "img") else null,
                NovelInfo(category = category, notice = NOTICE_TEXT), format = "epub",
            )
        }
        val titleLink = (if (rules?.get("searchTitle") != null) card.managedNode(rules, "searchTitle")
            else card.selectFirst(site.searchTitle)) ?: return null
        if (rules != null && !managedNovelVisible(titleLink)) return null
        val id = bookId(titleLink.attr("href"), base, op.origin) ?: return null
        val title = titleLink.text().replaceFirst(titlePrefix, "").trim().takeIf(String::isNotEmpty)
            ?: return null
        val authorText = card.managedValue(rules, "searchAuthor") ?: if (site == WebNovelSite.BIQUGE_CO) {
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
            if (rules == null) image(card, "img") else null,
            NovelInfo(
                synopsis = card.managedValue(rules, "searchSynopsis")
                    ?: site.searchSynopsis.takeIf(String::isNotEmpty)?.let { card.value(it) },
                latestChapter = site.searchLatest.takeIf(String::isNotEmpty)?.let { card.value(it) },
                category = category,
                notice = NOTICE_TEXT,
            ),
            format = "epub",
        )
    }

    override suspend fun getShareUrl(bookId: String): String {
        val root = nativeProfile()?.get("origin")?.toHttpUrl() ?: home
        return bookUrl(bookId, root).toString()
    }

    override suspend fun getDetail(bookId: String) = result {
        val op = operation("detail")
        val url = bookUrl(bookId, op.origin)
        detail(bookId, op.strictClient?.html(url) ?: page(url), op.rules, scopedSuduguTitleSelector(op))
    }

    override suspend fun refreshNovelDetail(bookId: String) = getDetail(bookId)

    private fun scopedSuduguTitleSelector(op: Operation): String? =
        if (op.suduguDevelopment) op.rules?.get("detailTitle") else null

    private fun suduguHeading(doc: Document, selector: String = ".itemtxt h1"): String? =
        doc.select(selector).firstOrNull(::managedNovelVisible)?.let { header ->
            // The public page nests a word-count badge in h1. Read the title, not the badge.
            header.selectFirst("a")?.takeIf(::managedNovelVisible)?.text()?.trim()?.takeIf(String::isNotEmpty)
                ?: header.ownText().trim().takeIf(String::isNotEmpty)
        }

    private fun detail(
        bookId: String, doc: Document, rules: ManagedNativeNovel? = null, scopedSuduguTitle: String? = null,
    ): SearchBook {
        if (site == WebNovelSite.XYUZHAIWU) {
            val items = doc.select(".xx ul li, .xx li")
            val title = doc.managedValue(rules, "detailTitle")
                ?: items.firstOrNull()?.text()?.trim()?.takeIf(String::isNotEmpty)
                ?: doc.meta("og:novel:book_name") ?: doc.value("h1")
            fun field(prefix: String): String? {
                val li = items.firstOrNull { it.text().trim().startsWith(prefix) } ?: return null
                return li.selectFirst("a")?.text()?.trim()?.takeIf(String::isNotEmpty)
                    ?: li.text().trim().removePrefix(prefix).removePrefix("：").removePrefix(":").trim().takeIf(String::isNotEmpty)
            }
            val synopsis = doc.managedValue(rules, "detailSynopsis") ?: doc.value(".jj, .intro, .bookintro, .book-intro")
            return book(
                bookId,
                title,
                author(doc.managedValue(rules, "detailAuthor") ?: field("作者")),
                if (rules == null) image(doc, "img[src*=image], .cover img, .bookimg img") else null,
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
        val title = if (scopedSuduguTitle != null) {
            suduguHeading(doc, scopedSuduguTitle) ?: throw SourceException.ParseError(
                "The configured Sudugu detail title was not found")
        } else doc.managedValue(rules, "detailTitle") ?: doc.meta("og:novel:book_name")
            ?: (if (site == WebNovelSite.SUDUGU && ManagedSourceCatalogRegistry.permitsDevelopmentSudugu(rules))
                    suduguHeading(doc) else null)
            ?: doc.value("h1 a") ?: doc.value("h1")
        return book(
            bookId,
            title,
            author(doc.managedValue(rules, "detailAuthor") ?: doc.meta("og:novel:author")
                ?: doc.meta("og:book:author") ?: doc.value("a[href*=authorarticle]")),
            if (rules == null) image(doc, ".bookimg img, .book-cover img, .bookImg img, .book-top img, .item img, .detail_pic img")
                ?: doc.meta("og:image")?.takeUnless { it.count { char -> char == ':' } > 1 } else null,
            NovelInfo(
                synopsis = doc.managedValue(rules, "detailSynopsis") ?: doc.meta("og:description") ?: doc.value(".des"),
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
        val op = operation("catalog")
        if (site == WebNovelSite.XYUZHAIWU) {
            return@result xyuzhaiwuChapters(bookId, op)
        }
        val start = bookUrl(bookId, op.origin)
        val chapters = linkedMapOf<String, ComicChapter>()
        // A sync during pagination affects the next operation, not this one.
        val managedCatalog = if (op.rules?.get("origin") != null) null
            else overrides()?.catalog?.takeUnless { it == site.catalog }
        var url = start
        var number = 1
        while (true) {
            val doc = op.strictClient?.html(url)
                ?: if (managedCatalog == null) page(url) else managedPage(url, directory = true)
            val count = chapters.size
            // Reuse the already validated public response. Never make a second
            // request or fall back after a network/access denial.
            val catalogSelector = op.rules?.get("catalog") ?: managedCatalog?.takeIf { doc.selectFirst(it) != null } ?: site.catalog
            collectCatalogLinks(doc, url, bookId, chapters, catalogSelector, op.rules != null || managedCatalog != null, op.origin)
            require(chapters.size > count) { tr("源站未返回章节目录") }
            number++
            url = nextDirectoryPage(doc, start, number) ?: break
            require(number <= 100) { tr("源站目录页数过多") }
        }
        chapters.values.toList()
    }

    private suspend fun xyuzhaiwuChapters(bookId: String, op: Operation): List<ComicChapter> {
        val rules = op.rules
        val num = site.bookPath.matchEntire(bookId)?.groupValues?.get(1)?.toIntOrNull()
            ?: error(tr("小说标识无效"))
        val start = op.origin.resolve("/${num / 1000}/$num/")!!
        val pagination = rules?.get("catalogNextClass")?.let { ".$it a[href]" } ?: ".showpage a[href]"
        val managed = op.strictClient
        suspend fun fetch(url: HttpUrl) = managed?.html(url)?.let { ManagedPublicPageGuard.publicView(it) } ?: page(url)
        val firstDoc = fetch(start)
        val pages = linkedMapOf(1 to firstDoc)
        val pageUrls = linkedMapOf(1 to start)
        val shard = if (managed == null) "\\d+" else (num / 1000).toString()
        val pageNumber = if (managed == null) "\\d+" else "[1-9][0-9]{0,2}"
        val pagePattern = Regex("^/$shard/${num}_($pageNumber)/?$")
        fun discoverUrls(doc: Document, current: HttpUrl): Map<Int, HttpUrl> =
            doc.select(pagination).mapNotNull { a ->
                val href = a.attr("href")
                val u = if (managed == null) sameSite(start, href, op.origin) else {
                    if (!managedNovelVisible(a) || href != href.trim() || href.length !in 1..384 ||
                        href.any { it.isISOControl() || it == '\\' }) return@mapNotNull null
                    current.resolve(href)?.takeIf {
                        it.isHttps && it.host == home.host && it.port == 443 && it.username.isEmpty() &&
                            it.password.isEmpty() && it.fragment == null && it.encodedQuery == null
                    }
                } ?: return@mapNotNull null
                val p = pagePattern.matchEntire(u.encodedPath)?.groupValues?.get(1)?.toIntOrNull()
                    ?: return@mapNotNull null
                if (p in 2..200 && p !in pages) p to u else null
            }.toMap()
        val pending = linkedMapOf<Int, HttpUrl>()
        pending.putAll(discoverUrls(firstDoc, start))
        val gate = Semaphore(4)
        while (pending.isNotEmpty() && pages.size < 200) {
            val batch = pending.entries.map { it.key to it.value }.sortedBy { it.first }.take(200 - pages.size)
            batch.forEach { (p, url) ->
                pending.remove(p)
                pageUrls[p] = url
            }
            val fetched = coroutineScope {
                batch.map { (p, u) -> async { gate.withPermit { p to fetch(u) } } }.awaitAll()
            }
            for ((p, doc) in fetched) {
                pages[p] = doc
                discoverUrls(doc, pageUrls.getValue(p)).forEach { (np, nu) ->
                    if (np !in pages) pending.putIfAbsent(np, nu)
                }
            }
        }

        val chapters = linkedMapOf<String, ComicChapter>()
        pages.keys.sorted().forEach { p ->
            val doc = pages.getValue(p)
            val base = if (op.strictClient == null) doc.baseUri().toHttpUrl() else pageUrls.getValue(p)
            collectCatalogLinks(doc, base, bookId, chapters, rules?.get("catalog") ?: site.catalog, rules != null, op.origin)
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
        origin: HttpUrl,
    ) {
        doc.select(selector).forEach { link ->
            if (enforceVisibility && !managedNovelVisible(link)) return@forEach
            val target = sameSite(base, link.attr("href"), origin) ?: return@forEach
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
        val op = operation("reader", "nextPage")
        val firstUrl = sameSite(op.origin, chapterId, op.origin)?.takeIf { it.encodedPath == chapterId }
            ?: error(tr("章节标识无效"))
        val first = chapterKey(firstUrl)?.takeIf { it.page == 1 } ?: error(tr("章节标识无效"))
        val parts = mutableListOf<NovelPart.Text>()
        val rules = op.rules
        val managedReader = rules?.get("reader") ?: if (rules?.get("origin") != null) null
            else overrides()?.reader?.takeUnless { it == site.reader }
        var url = firstUrl
        var number = 1
        while (true) {
            suspend fun fetchChapterPage(): Pair<Document, List<NovelPart.Text>> {
                val doc = op.strictClient?.html(url)
                    ?: if (managedReader == null) page(url) else managedPage(url, directory = false)
                val actualUrl = if (op.strictClient == null) doc.baseUri().toHttpUrl() else url
                require(chapterKey(actualUrl) == first.copy(page = number)) { tr("源站正文与所选章节不匹配") }
                require(doc.selectFirst(accessGate) == null) { tr("此章非公开免费正文") }
                val body = (if (rules?.get("reader") != null) doc.managedNode(rules, "reader")
                    else managedReader?.let { doc.selectFirst(it) } ?: doc.selectFirst(site.reader))
                    ?: error(tr("源站未返回可读正文"))
                if (managedReader != null || rules != null) require(managedNovelVisible(body)) {
                    "The selected public chapter is not visible"
                }
                body.select("script, style, noscript, iframe, .adsbygoogle, .ad, .ads").remove()
                val cleaned = body.clone()
                if (rules != null) cleaned.select("[hidden], [aria-hidden=true], [data-gated=true], .hidden, .sr-only").remove()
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
            val nextSelector = rules?.get("nextPage")
            val next = nextNovelPage(doc, url, firstUrl, number, nextSelector ?: site.nextChapterPage,
                requireVisibleScope = op.suduguDevelopment && nextSelector != null)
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
        // This is an internal durable source-ID marker, not a network target.
        // Old queue entries keep working when the live public host is moved again.
        val url = bookUrl(bookId, home)
        val safeName = bookId.trim('/').replace('/', '_').ifBlank { site.sourceId }
        DownloadInfo(
            url = url.newBuilder().fragment(EPUB_MARKER).build().toString(),
            fileName = "$safeName.epub",
            format = "epub",
            referer = home.toString(),
        )
    }

    internal fun bookIdFromDownloadUrl(url: HttpUrl): String {
        require(url.isHttps && url.host == home.host && url.port == 443 && url.username.isEmpty() &&
            url.password.isEmpty() && url.encodedQuery == null && url.fragment == EPUB_MARKER) {
            tr("小说下载地址无效")
        }
        return url.encodedPath.takeIf(site.bookPath::matches) ?: error(tr("小说标识无效"))
    }

    private fun nextDirectoryPage(doc: Document, start: HttpUrl, number: Int): HttpUrl? {
        if (site != WebNovelSite.SUDUGU) return null
        val link = doc.selectFirst("#pages a:matchesOwn(^下一页$)[href]") ?: return null
        if (link.attr("href") == "#") return null
        val expected = start.resolve(number.toString())
        return sameSite(start, link.attr("href"), start)?.takeIf { it == expected }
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

    private fun bookId(href: String, base: HttpUrl, origin: HttpUrl): String? =
        sameSite(base, href, origin)?.encodedPath?.takeIf(site.bookPath::matches)

    private fun bookUrl(bookId: String, origin: HttpUrl): HttpUrl {
        require(site.bookPath.matches(bookId)) { tr("小说标识无效") }
        return origin.resolve(bookId)!!
    }

    private fun sameSite(base: HttpUrl, href: String, origin: HttpUrl): HttpUrl? = href.takeIf(String::isNotBlank)
        ?.let(base::resolve)?.takeIf {
            it.isHttps && it.host == origin.host && it.port == origin.port && it.username.isEmpty() && it.password.isEmpty()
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
