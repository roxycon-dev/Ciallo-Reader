package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import com.example.comments.IhuabenCommentProvider
import com.example.comments.unsupportedComments
import com.example.source.*
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Only individually verified, public guest sites belong in this registry. */
object PublicNovelSources {
    // CZBooks failed its live whole-book audit (403); it is deliberately not published.
    val ids = setOf("quanben", "ihuaben", "sfacg", "fanqie")
    fun create(context: Context, id: String): PublicNovelSource? = if (id !in ids) null else when (id) {
        "czbooks" -> PublicNovelSource(context, PublicNovelSite.CZBOOKS)
        "quanben" -> PublicNovelSource(context, PublicNovelSite.QUANBEN)
        "ihuaben" -> PublicNovelSource(context, PublicNovelSite.IHUABEN)
        "sfacg" -> PublicNovelSource(context, PublicNovelSite.SFACG)
        "fanqie" -> PublicNovelSource(context, PublicNovelSite.FANQIE)
        "linovel" -> PublicNovelSource(context, PublicNovelSite.LINOVEL)
        else -> null
    }
    fun all(context: Context) = ids.mapNotNull { create(context, it) }
}

enum class PublicNovelSite(val sourceId: String, val label: String, val home: String) {
    CZBOOKS("czbooks", "小说狂人", "https://czbooks.net/"),
    QUANBEN("quanben", "全本小说网", "https://www.quanben.io/"),
    IHUABEN("ihuaben", "话本小说", "https://www.ihuaben.com/"),
    SFACG("sfacg", "SF轻小说", "https://m.sfacg.com/"),
    LINOVEL("linovel", "轻之文库", "https://www.linovel.net/"),
    FANQIE("fanqie", "番茄小说（公开聚合）", "https://fanqienovel.com/")
}

/** No account, credential store, or browser cookies are used by this adapter. */
class PublicNovelSource(
    context: Context,
    val site: PublicNovelSite,
    private val baseUrl: HttpUrl = site.home.toHttpUrl(),
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {
    override val id = site.sourceId
    override val name = site.label
    // The reader and EPUB writer share the same text and illustration extraction.
    override suspend fun getCoverHeaders(url: String): Map<String, String> =
        if (site == PublicNovelSite.QUANBEN && url.toHttpUrlOrNull()?.let(ManagedPublicTransfer::isRoute) == true)
            emptyMap() else mapOf("Referer" to baseUrl.toString())
    override val supportsInlineArtwork = true
    override val capabilities: SourceCapabilities
        get() = SourceCapabilities(supportEbook = true, supportOnlineText = true, supportDownload = true)
    internal val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS).build())
    private val fanqie by lazy { FanqieGateway(http, client) }
    private val sfComments by lazy { SfacgCommentGateway(http) }
    private val ihuabenComments by lazy {
        if (client == null && baseUrl.toString() == site.home) IhuabenCommentProvider()
        else IhuabenCommentProvider(http, "https://so.ihuaben.com/".toHttpUrl(), baseUrl)
    }

    override val supportsNovelComments: Boolean
        get() = site == PublicNovelSite.FANQIE || site == PublicNovelSite.SFACG || site == PublicNovelSite.IHUABEN

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = when (site) {
        PublicNovelSite.FANQIE -> fanqie.commentSummary(bookId, chapterId)
        PublicNovelSite.SFACG -> sfComments.summary(bookId, chapterId)
        PublicNovelSite.IHUABEN -> ihuabenComments.getChapterCommentSummary(bookId, chapterId)
        else -> unsupportedComments()
    }

    override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
        when (site) {
            PublicNovelSite.FANQIE -> fanqie.paragraphComments(bookId, chapterId, paragraphIndex, anchorId, cursor)
            PublicNovelSite.SFACG -> sfComments.paragraph(chapterId, paragraphIndex, anchorId, cursor)
            PublicNovelSite.IHUABEN -> ihuabenComments.getParagraphComments(bookId, chapterId, paragraphIndex, anchorId, cursor)
            else -> unsupportedComments()
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) = when (site) {
        PublicNovelSite.SFACG -> sfComments.chapterComments(chapterId, cursor)
        PublicNovelSite.FANQIE -> fanqie.chapterComments(bookId, chapterId, cursor)
        else -> unsupportedComments()
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = when (site) {
        PublicNovelSite.FANQIE -> fanqie.bookReviews(bookId, cursor)
        PublicNovelSite.SFACG -> sfComments.bookReviews(bookId, cursor)
        PublicNovelSite.IHUABEN -> ihuabenComments.getBookReviews(bookId, cursor)
        else -> unsupportedComments()
    }

    override suspend fun getCommentReplies(bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?) =
        when (site) {
            PublicNovelSite.IHUABEN -> ihuabenComments.getCommentReplies(bookId, chapterId, commentId, paragraphAnchorId, cursor)
            else -> unsupportedComments()
        }
    private val publicHosts = setOf(baseUrl.host) + when (site) {
        PublicNovelSite.IHUABEN -> setOf("so.ihuaben.com")
        PublicNovelSite.SFACG -> setOf("s.sfacg.com", "book.sfacg.com")
        else -> emptySet()
    }
    private val nativeHttp by lazy { ManagedNativeNovelTransport(publicHosts, client) }
    private fun nativeRules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private fun operationRules(vararg prefixes: String): Pair<ManagedNativeNovel?, Boolean> =
        when (site) {
            PublicNovelSite.SFACG -> ManagedSourceCatalogRegistry.resolveDevelopmentSfacgOperation(*prefixes)
            PublicNovelSite.IHUABEN -> ManagedSourceCatalogRegistry.resolveDevelopmentIhuabenOperation(*prefixes)
            else -> nativeRules()?.forOperation(*prefixes) to false
        }
    private suspend fun html(url: HttpUrl, rules: ManagedNativeNovel?, keepSfNative: Boolean = false) =
        if (rules == null || keepSfNative) page(url) else nativeHttp.html(url)

    private fun validId(id: String): String = id.also {
        require(it.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { tr("小说标识无效") }
    }
    internal fun bookUrl(bookId: String): HttpUrl = if (site == PublicNovelSite.FANQIE)
        baseUrl.newBuilder().addPathSegment("page").addPathSegment(validId(bookId)).build()
        else if (site == PublicNovelSite.SFACG)
        baseUrl.newBuilder().addPathSegment("b").addPathSegment(validId(bookId)).addPathSegment("").build()
        else if (site == PublicNovelSite.IHUABEN || site == PublicNovelSite.LINOVEL)
        baseUrl.newBuilder().addPathSegment("book").addPathSegment(validId(bookId) + ".html").build()
        else baseUrl.newBuilder().addPathSegment("n").addPathSegment(validId(bookId))
            .apply { if (site == PublicNovelSite.QUANBEN) addPathSegment("") }.build()
    internal fun bookId(url: HttpUrl): String {
        require(url.host == baseUrl.host && url.scheme == baseUrl.scheme) { tr("小说地址不属于当前源") }
        val pattern = when (site) {
            PublicNovelSite.FANQIE -> "^/page/([0-9]{18,20})$"
            PublicNovelSite.IHUABEN, PublicNovelSite.LINOVEL -> "^/book/([0-9]+)\\.html$"
            PublicNovelSite.SFACG -> "^/b/([0-9]+)/?$"
            else -> "^/n/([A-Za-z0-9_-]+)/?$"
        }
        return validId(Regex(pattern).matchEntire(url.encodedPath)?.groupValues?.get(1)
            ?: error("小说下载地址无效"))
    }
    override suspend fun getShareUrl(bookId: String) = bookUrl(bookId).toString()

    internal suspend fun page(url: HttpUrl): Document = guestNovelIoRetry { pageOnce(url) }

    private suspend fun pageOnce(url: HttpUrl, userAgent: String = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36"): Document = withContext(Dispatchers.IO) {
        val hosts = publicHosts
        require(url.host in hosts && url.scheme == baseUrl.scheme) { tr("源站页面地址异常") }
        val request = Request.Builder().url(url).header("User-Agent", userAgent)
            .header("Referer", baseUrl.toString()).header("Accept", "text/html").build()
        http.newCall(request).executeCancellable().use { response ->
            if (response.code == 408 || response.code == 429 || response.code in 500..599) {
                throw SourceException.NetworkError("$name HTTP ${response.code}")
            }
            require(response.isSuccessful) { "$name 暂时无法免登录访问（HTTP ${response.code}）" }
            require(response.request.url.host in hosts) { tr("源站跳转到了其他网站") }
            val html = response.readNovelHtml(6 * 1024 * 1024)
            SourceResponse.problem(html)?.let { error(it) }
            val doc = Jsoup.parse(html, url.toString())
            require(!doc.title().contains("找不到") && !doc.title().contains("Redirecting", true)) { tr("源站未返回小说页面") }
            doc
        }
    }
    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(e.message ?: "$name 网络中断", e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "$name 读取失败")) }
    }
    private fun meta(doc: Document, key: String) = doc.selectFirst("meta[property='$key']")?.attr("content").orEmpty()

    override suspend fun search(keyword: String) = result {
        if (keyword.isBlank()) return@result emptyList<SearchBook>()
        if (site == PublicNovelSite.FANQIE) return@result fanqie.search(keyword)
        val (rules, keepSfNative) = operationRules("search")
        val url = if (site == PublicNovelSite.CZBOOKS) baseUrl.newBuilder().addPathSegment("s").addPathSegment(keyword.trim()).build()
            else if (site == PublicNovelSite.IHUABEN) "https://so.ihuaben.com/search".toHttpUrl().newBuilder().useNativePath(rules, "searchPath")
                .addQueryParameter(rules?.value("searchParam", "keyword") ?: "keyword", keyword.trim()).build()
            else if (site == PublicNovelSite.SFACG) "https://s.sfacg.com/".toHttpUrl().newBuilder().useNativePath(rules, "searchPath")
                .addQueryParameter(rules?.value("searchParam", "Key") ?: "Key", keyword.trim()).addQueryParameter("S", "1").build()
            else if (site == PublicNovelSite.LINOVEL) baseUrl.newBuilder().addPathSegment("search").addPathSegment("").addQueryParameter("kw", keyword.trim()).build()
            else baseUrl.newBuilder().addPathSegment("index.php").useNativePath(rules, "searchPath").addQueryParameter("c", "book")
                .addQueryParameter("a", "search").addQueryParameter(rules?.value("searchParam", "keywords") ?: "keywords", keyword.trim()).build()
        require(url.queryParameterNames.none { url.queryParameterValues(it).size > 1 }) { "Duplicate source search parameter" }
        val doc = html(url, rules, keepSfNative)
        if (site == PublicNovelSite.IHUABEN && keepSfNative) requireManagedNovelOpenPage(doc)
        if (site == PublicNovelSite.SFACG) {
            requireManagedNovelOpenPage(doc)
            // The original ASP.NET search lists public results inside its postback form.
            // Only normal results in the original site's known table get this exception.
            val originalSearch = url.host == "s.sfacg.com" && url.encodedPath == "/" &&
                url.queryParameter("S") == "1" && url.queryParameter("Key") != null
            val results = doc.selectFirst("form#form1[method=post] table.comic_cover.space10px").takeIf { originalSearch }
            val form = results?.closest("form")
            val scope = results ?: doc
            return@result scope.select(rules?.get("searchCards") ?: "a[href*='book.sfacg.com/Novel/']").mapNotNull { card ->
                val selector = rules?.get("searchTitle")
                val a = if (selector != null) card.selectFirst(selector) ?: return@mapNotNull null else card
                if (!managedNovelVisible(card, form) || !managedNovelVisible(a, form)) return@mapNotNull null
                if (form != null && a.closest("table") !== results) return@mapNotNull null
                val book = url.resolve(a.attr("href")) ?: return@mapNotNull null
                if (!book.isHttps || book.host != "book.sfacg.com" || book.port != 443 ||
                    book.username.isNotEmpty() || book.password.isNotEmpty()) return@mapNotNull null
                val resource = Regex("^/Novel/([0-9]+)/?$").matchEntire(book.encodedPath)?.groupValues?.get(1) ?: return@mapNotNull null
                if (a.text().isBlank()) return@mapNotNull null
                fun field(name: String): String? = rules?.get(name)?.let(card::selectFirst)
                    ?.takeIf { managedNovelVisible(it, form) }?.text()
                SearchBook(resource, id, a.text(), field("searchAuthor").orEmpty(),
                    format = "epub", language = "中文", novelInfo = NovelInfo(synopsis = field("searchSynopsis"),
                        translation = "中文原创", notice = "只支持整本公开作品；目录含 VIP 或锁定章节时会拒绝整本下载。"))
            }.distinctBy { it.id }
        }
        if (site == PublicNovelSite.LINOVEL) {
            return@result doc.select("a.search-book[href]").mapNotNull { a ->
                val resource = baseUrl.resolve(a.attr("href"))?.let { runCatching { bookId(it) }.getOrNull() } ?: return@mapNotNull null
                val title = a.selectFirst(".book-title")?.text().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                SearchBook(resource, id, title, a.selectFirst(".desc p")?.text().orEmpty().removeSuffix("/ 著").trim(),
                    cover = a.selectFirst("img[src]")?.absUrl("src"), format = "epub", language = "中文")
            }.distinctBy { it.id }
        }
        val cards = doc.select(rules?.get("searchCards") ?: when (site) {
            PublicNovelSite.CZBOOKS -> ".novel-list .novel-item"
            PublicNovelSite.IHUABEN -> ".searchresult"
            else -> ".list2"
        })
        require(cards.isNotEmpty() || doc.text().contains("没有") || doc.text().contains("沒有") || doc.text().contains("找不到")) {
            "源站搜索结果格式变化，请稍后重试"
        }
        cards.mapNotNull { card ->
            if (rules != null && !managedNovelVisible(card)) return@mapNotNull null
            val a = card.selectFirst(rules?.get("searchTitle") ?: when (site) {
                PublicNovelSite.CZBOOKS -> ".novel-item-title a, .novel-item-thumbnail a, a[href*=/n/]"
                PublicNovelSite.IHUABEN -> "h2 a[href]"
                else -> "h3 a[href]"
            })
                ?: return@mapNotNull null
            if (rules != null && !managedNovelVisible(a)) return@mapNotNull null
            val link = baseUrl.resolve(a.attr("href")) ?: return@mapNotNull null
            if (site == PublicNovelSite.QUANBEN && rules != null && !ManagedPublicTransfer.validEndpoint(link))
                return@mapNotNull null
            val resource = runCatching { bookId(link) }.getOrNull() ?: return@mapNotNull null
            val title = if (site == PublicNovelSite.CZBOOKS) card.selectFirst(".novel-item-title")?.text().orEmpty() else a.text()
            if (title.isBlank()) return@mapNotNull null
            SearchBook(resource, id, title,
                card.managedValue(rules, "searchAuthor") ?: card.selectFirst(when (site) {
                    PublicNovelSite.CZBOOKS -> ".novel-item-author a"
                    PublicNovelSite.IHUABEN -> "p.text-muted a"
                    else -> "p.author, .author"
                })?.text().orEmpty(),
                cover = when {
                    site == PublicNovelSite.QUANBEN && rules != null -> card.select("img[src]").asSequence()
                        .filter(::managedNovelVisible).mapNotNull { image ->
                            managedNovelSameOriginAsset(baseUrl, url, image.attr("src"))
                        }.firstOrNull()
                    site == PublicNovelSite.IHUABEN || rules != null -> null
                    else -> card.selectFirst("img[src]")?.absUrl("src")
                }, format = "epub", language = "中文",
                novelInfo = NovelInfo(synopsis = card.managedValue(rules, "searchSynopsis"),
                    latestChapter = card.selectFirst(".novel-item-newest-chapter a")?.text(),
                    status = card.selectFirst(".novel-item-state")?.text(), translation = "中文", notice = "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"))
        }.distinctBy { it.id }
    }

    private val discovery by lazy { HtmlNovelDiscovery(id, baseUrl, { url ->
        if (site == PublicNovelSite.SFACG && url == baseUrl) {
            // The mobile root currently serves a soft 404. The desktop site's public
            // recommendation page has the same numeric identities as /b/{id}/.
            page("https://book.sfacg.com/".toHttpUrl()).also { doc ->
                doc.select("a[href]").forEach { a ->
                    val u = "https://book.sfacg.com/".toHttpUrl().resolve(a.attr("href"))
                    if (u?.host == "book.sfacg.com") Regex("^/Novel/([0-9]+)/?$").matchEntire(u.encodedPath)?.let {
                        a.attr("href", bookUrl(it.groupValues[1]).toString())
                    }
                }
            }
        } else page(url)
    }, { url ->
        runCatching { bookId(url) }.getOrNull()
    }, fetchManaged = { url, json ->
        if (json) {
            val payload = if (site == PublicNovelSite.SFACG && isSfPublicLatestRequest(url)) nativeHttp.sfPublicLatest(url)
                else nativeHttp.jsonp(url)
            Jsoup.parse("<body></body>", url.toString()).also { doc -> doc.body().text(payload) }
        } else nativeHttp.html(url)
    }) }
    private val fanqieDiscovery by lazy { FanqieDiscovery(baseUrl, http, client) }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = result {
        if (site == PublicNovelSite.FANQIE) fanqieDiscovery.catalog(nativeRules())
        else {
            val (rules, keepSfNative) = operationRules("discover")
            discovery.catalog(rules, keepSfNative)
        }
    }
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result {
        if (site == PublicNovelSite.FANQIE) fanqieDiscovery.discover(query, nativeRules())
        else {
            val (rules, keepSfNative) = operationRules("discover")
            discovery.discover(query, rules, keepSfNative)
        }
    }

    override suspend fun getDetail(bookId: String) = result { detail(bookId) }
    override suspend fun refreshNovelDetail(bookId: String) = result { detail(bookId) }
    private suspend fun detail(bookId: String): SearchBook {
        if (site == PublicNovelSite.FANQIE) return fanqie.detail(bookId)
        val (rules, keepSfNative) = operationRules("detail")
        val workUrl = bookUrl(bookId)
        val doc = html(workUrl, rules, keepSfNative)
        val title: String
        val author: String
        val synopsis: String
        if (site == PublicNovelSite.CZBOOKS) {
            title = doc.selectFirst(".novel-detail .title")?.ownText().orEmpty().trim().removeSurrounding("《", "》")
            author = doc.selectFirst(".novel-detail .author a")?.text().orEmpty()
            synopsis = doc.selectFirst(".novel-detail .description")?.text().orEmpty()
        } else if (site == PublicNovelSite.LINOVEL) {
            title = doc.selectFirst("h1.book-title")?.text().orEmpty()
            author = doc.selectFirst(".book-author")?.text().orEmpty().removeSuffix("/ 著").trim()
            synopsis = doc.selectFirst(".book-intro")?.text().orEmpty()
        } else if (site == PublicNovelSite.SFACG) {
            title = doc.selectFirst(".book_newtitle")?.text().orEmpty()
            author = doc.selectFirst(".book_info3")?.ownText().orEmpty().substringBefore('/')
            synopsis = doc.selectFirst(".book_Profile, .book_profile")?.text().orEmpty()
        } else if (site == PublicNovelSite.IHUABEN) {
            title = doc.selectFirst("h1")?.text().orEmpty()
            author = doc.select("a[href*=user.ihuaben.com]").firstOrNull {
                it.text().isNotBlank() && Regex("/[0-9]+/?$").containsMatchIn(it.attr("href"))
            }?.text().orEmpty()
            synopsis = doc.selectFirst(".bookintro, .book-intro, .bookIntro")?.text().orEmpty()
        } else {
            title = meta(doc, "og:novel:book_name").ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
            author = meta(doc, "og:novel:author")
            synopsis = doc.selectFirst(".description")?.text().orEmpty()
        }
        val effectiveTitle = doc.managedValue(rules, "detailTitle") ?: title
        val effectiveAuthor = doc.managedValue(rules, "detailAuthor") ?: author
        val effectiveSynopsis = doc.managedValue(rules, "detailSynopsis") ?: synopsis
        require(effectiveTitle.isNotBlank()) { tr("未找到小说标题") }
        var vipNotice: String? = null
        val toc = if (site == PublicNovelSite.CZBOOKS) {
            parseChapters(bookId, doc)
        } else if (site in setOf(PublicNovelSite.SFACG, PublicNovelSite.IHUABEN, PublicNovelSite.LINOVEL)) {
            try {
                chapters(bookId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (listOf("VIP", "付费", "锁定", "非公开").any { msg.contains(it, ignoreCase = true) }) {
                    vipNotice = msg
                    emptyList()
                } else {
                    throw e
                }
            }
        } else {
            chapters(bookId)
        }
        return SearchBook(bookId, id, effectiveTitle, effectiveAuthor,
            cover = when {
                site == PublicNovelSite.QUANBEN && rules != null ->
                    managedNovelSameOriginAsset(baseUrl, workUrl, meta(doc, "og:image"))
                rules == null || keepSfNative -> meta(doc, "og:image").takeIf(String::isNotBlank)
                else -> null
            },
            description = effectiveSynopsis, format = "epub", language = "中文", novelInfo = NovelInfo(synopsis = effectiveSynopsis,
                status = meta(doc, "og:novel:status").takeIf { it.isNotBlank() }
                    ?: doc.selectFirst(".novel-detail .state")?.text(),
                chapterCount = toc.size.takeIf { it > 0 },
                latestChapter = toc.lastOrNull()?.title,
                translation = "中文",
                notice = vipNotice ?: "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"))
    }
    override suspend fun getChapters(bookId: String) = result { chapters(bookId) }
    internal suspend fun chapters(bookId: String): List<ComicChapter> {
        if (site == PublicNovelSite.FANQIE) return fanqie.chapters(bookId)
        val (rules, keepSfNative) = operationRules("catalog", "chapterTitle")
        if (site == PublicNovelSite.LINOVEL) {
            val doc = page(bookUrl(bookId))
            val volumes = doc.select(".catalog-list .volume-wrp")
            require(volumes.isNotEmpty()) { tr("轻之文库未返回完整分卷目录") }
            val numbered = volumes.map { volume ->
                val title = volume.selectFirst(".volume .title")?.text().orEmpty()
                val number = Regex("^第([0-9]+)卷").find(title)?.groupValues?.get(1)?.toIntOrNull()
                    ?: error("分卷顺序无法确认，未下载乱序小说")
                Triple(number, title, volume)
            }
            require(numbered.map { it.first }.distinct().size == numbered.size) { tr("分卷编号重复，无法确认顺序") }
            val chapters = numbered.sortedBy { it.first }.flatMap { (_, volumeTitle, volume) ->
                volume.select(".chapter-list a[href]").map { a ->
                    val link = baseUrl.resolve(a.attr("href")) ?: error("章节地址无效")
                    require(link.host == baseUrl.host && Regex("^/book/$bookId/[0-9]+\\.html$").matches(link.encodedPath)) { tr("轻之文库章节归属异常") }
                    require(a.select(".icon-lock, .vip").isEmpty() && a.text().isNotBlank() && !a.text().contains("删掉了")) {
                        "源站目录含锁定、删除或无标题章节，不能完整下载"
                    }
                    ComicChapter(link.toString(), a.ownText(), volume = volumeTitle, order = 0f)
                }
            }
            require(chapters.size in 1..30_000 && chapters.map { it.id }.distinct().size == chapters.size) { tr("轻之文库目录为空或重复") }
            return chapters.mapIndexed { i, c -> c.copy(order = i.toFloat()) }
        }
        if (site == PublicNovelSite.SFACG) {
            val tocUrl = baseUrl.newBuilder().addPathSegment("i").useNativePath(rules, "catalogPath")
                .addPathSegment(validId(bookId)).addPathSegment("").build()
            val doc = html(tocUrl, rules, keepSfNative)
            val links = doc.select(rules?.get("catalog") ?: ".mulu_list a[href]")
                .filter { rules == null || managedNovelVisible(it) }
            require(links.isNotEmpty()) { tr("SF 未返回完整目录") }
            require(links.none { it.select(".icon-lock2, .icon-lock, .vip").isNotEmpty() } &&
                (rules?.get("catalog") == null || doc.select(".mulu_list .icon-lock2, .mulu_list .icon-lock, .mulu_list .vip").isEmpty())) {
                "此书含 VIP 或锁定章节，不能免登录完整下载；请另选全本公开作品"
            }
            return links.mapIndexed { i, a ->
                val link = baseUrl.resolve(a.attr("href")) ?: error("章节地址无效")
                require(link.host == baseUrl.host && Regex("^/c/[0-9]+/$").matches(link.encodedPath) && a.text().isNotBlank()) { tr("SF 目录结构变化") }
                ComicChapter(link.toString(), a.text(), order = i.toFloat())
            }.also { require(it.size <= 30_000 && it.map { c -> c.id }.distinct().size == it.size) { tr("SF 目录异常") } }
        }
        if (site == PublicNovelSite.IHUABEN) {
            val url = baseUrl.newBuilder().addPathSegments("book/chapters").useNativePath(rules, "catalogPath")
                .addPathSegment(validId(bookId)).build()
            val request = Request.Builder().url(url).header("Referer", bookUrl(bookId).toString()).header("User-Agent", "Mozilla/5.0").build()
            val data = if (rules != null && !keepSfNative) nativeHttp.json(url) else http.newCall(request).executeCancellable().use { response ->
                require(response.isSuccessful) { "话本目录请求失败（HTTP ${response.code}）" }
                SourceResponse.jsonObject(response.readSourceText(6 * 1024 * 1024))
            }
            require(data.optInt("code", -1) == 0) { tr("话本未返回公开目录") }
            val items = data.getJSONArray(rules?.value("catalogListKey", "chapters") ?: "chapters")
            require(items.length() in 1..30_000) { tr("话本目录为空或过大") }
            return (0 until items.length()).map { i ->
                val item = items.getJSONObject(i)
                require(item.optString("chapterType") == "FREE" && item.optString("status") == "PUBLISHED") {
                    "此书含付费或非公开章节，不能免登录完整下载；请另选全本公开作品"
                }
                require(item.optString("bookId") == bookId) { tr("话本目录归属异常") }
                val chapter = item.getLong("chapterId")
                val chapterTitle = item.optString(rules?.value("chapterTitleKey", "title") ?: "title")
                require(chapter > 0 && chapterTitle.isNotBlank()) { tr("章节标识或标题为空") }
                ComicChapter(baseUrl.resolve("book/$bookId/$chapter.html")!!.toString(), chapterTitle, order = i.toFloat())
            }.also { require(it.map { c -> c.id }.distinct().size == it.size) { tr("话本目录有重复章节地址") } }
        }
        val url = if (site == PublicNovelSite.QUANBEN) bookUrl(bookId).newBuilder()
            .addPathSegment(rules?.get("catalogPath")?.removePrefix("/") ?: "list.html").build() else bookUrl(bookId)
        val doc = html(url, rules, keepSfNative)
        if (site == PublicNovelSite.QUANBEN) {
            quanbenListJsonpUrl(doc, baseUrl)?.let { (callback, jsonpUrl) ->
                val raw = if (rules != null) nativeHttp.jsonp(jsonpUrl) else guestNovelIoRetry {
                    val request = Request.Builder().url(jsonpUrl)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36")
                        .header("Referer", url.toString())
                        .header("Accept", "*/*")
                        .build()
                    http.newCall(request).executeCancellable().use { response ->
                        require(response.request.url.host == baseUrl.host && response.request.url.scheme == baseUrl.scheme) { tr("源站页面地址异常") }
                        require(response.isSuccessful) { "$name 目录请求失败（HTTP ${response.code}）" }
                        response.readSourceText(8 * 1024 * 1024)
                    }
                }
                val list = parseQuanbenJsonpHtml(raw, callback, baseUrl, rules?.get("catalogContentKey") ?: "content")
                if (rules != null) requireManagedNovelOpenPage(list)
                return parseChapters(bookId, list, rules)
            }
        }
        return parseChapters(bookId, doc, rules)
    }

    internal fun quanbenListJsonpUrl(listDoc: Document, rootBase: HttpUrl = baseUrl): Pair<String, HttpUrl>? {
        val html = listDoc.html()
        val bookNum = Regex("""load_more\(\s*'(\d+)'\s*\)""").find(html)?.groupValues?.get(1) ?: return null
        val callback = Regex("""var\s+callback\s*=\s*'([A-Za-z0-9_]+)'""").find(html)?.groupValues?.get(1) ?: "cb12345"
        val encoded = quanbenEncodeCallback(callback)
        val url = rootBase.newBuilder()
            .encodedPath("/index.php")
            .addQueryParameter("c", "book")
            .addQueryParameter("a", "list.jsonp")
            .addQueryParameter("callback", callback)
            .addQueryParameter("book_id", bookNum)
            .addQueryParameter("b", encoded)
            .build()
        return callback to url
    }

    internal fun parseQuanbenJsonpHtml(raw: String, callback: String, rootBase: HttpUrl = baseUrl, contentKey: String = "content"): Document {
        val trimmed = raw.trim().trimEnd(';')
        val payload = when {
            trimmed.startsWith("{") -> trimmed
            else -> {
                // 2026-12 实测：列表页定义 `function d<callback>(data)`，JSONP 响应也以
                // `d<callback>({...});` 包裹（旧版无 d 前缀）。两种都接受。
                val prefix = Regex("^(?:d)?${Regex.escape(callback)}\\s*\\(").find(trimmed)
                    ?: error("全本小说目录 JSONP 回调不匹配")
                val inner = trimmed.substring(prefix.range.last + 1).trim()
                require(inner.endsWith(")")) { tr("全本小说目录 JSONP 格式异常") }
                inner.dropLast(1).trim()
            }
        }
        val content = SourceResponse.jsonObject(payload).optString(contentKey)
        require(content.isNotBlank()) { tr("全本小说未返回完整目录内容") }
        return Jsoup.parse(content, rootBase.toString())
    }
    private fun parseChapters(bookId: String, doc: Document, rules: ManagedNativeNovel? = null): List<ComicChapter> {
        val links = rules?.get("catalog")?.let { doc.select(it) }
            ?: (doc.selectFirst(if (site == PublicNovelSite.CZBOOKS) "#chapter-list" else ".list3")
                ?: error("源站未返回完整章节目录")).select("a[href]")
        val chapters = links.mapNotNull { a ->
            if (rules != null && !managedNovelVisible(a)) return@mapNotNull null
            val url = baseUrl.resolve(a.attr("href")) ?: return@mapNotNull null
            if (url.host != baseUrl.host || !url.encodedPath.startsWith("/n/${validId(bookId)}/") || a.text().isBlank()) return@mapNotNull null
            if (site == PublicNovelSite.QUANBEN && rules != null && !ManagedPublicTransfer.validEndpoint(url))
                return@mapNotNull null
            require(!a.text().contains("[锁]") && !a.hasClass("vip")) { tr("此书含非公开章节，不能免登录整本下载") }
            ComicChapter(url.toString(), a.text(), order = 0f)
        }
        require(chapters.isNotEmpty() && chapters.map { it.id }.distinct().size == chapters.size) { tr("小说目录为空或存在重复章节地址") }
        require(chapters.size <= 30_000) { tr("小说目录过大") }
        return chapters.mapIndexed { index, c -> c.copy(order = index.toFloat()) }
    }

    internal suspend fun chapterParts(chapterId: String): List<NovelPart> {
        if (site == PublicNovelSite.FANQIE) return fanqie.parts(chapterId)
        val (rules, keepSfNative) = operationRules("reader")
        val first = chapterId.toHttpUrl()
        if (site == PublicNovelSite.QUANBEN && rules != null) {
            require(first.host == baseUrl.host && first.port == baseUrl.port && ManagedPublicTransfer.validEndpoint(first)) {
                "Unexpected managed Quanben chapter origin"
            }
        }
        var url = first
        val all = mutableListOf<NovelPart>()
        for (number in 1..128) {
            val doc = html(url, rules, keepSfNative)
            val next = nextNovelPage(doc, url, first, number)
            all += publicPageParts(doc, url, next != null, rules, keepSfNative)
            if (next == null) {
                validateParts(all)
                return all
            }
            url = next
        }
        error("章节分页过多，请打开在线目录核对")
    }

    private fun publicPageParts(
        doc: Document, url: HttpUrl, continues: Boolean, rules: ManagedNativeNovel?, keepSfNative: Boolean,
    ): List<NovelPart> {
        val selector = rules?.get("reader")
        val root = doc.selectFirst(selector ?: when (site) {
            PublicNovelSite.CZBOOKS -> ".content"
            PublicNovelSite.IHUABEN -> "#contentsource[data-ssr-read=true]"
            PublicNovelSite.SFACG -> ".yuedu"
            PublicNovelSite.LINOVEL -> "#readerArticle"
            else -> "#content"
        })
            ?: error("未找到章节正文，不能保存空章")
        if (rules != null) require(managedNovelVisible(root)) { "Selected public chapter is hidden" }
        if (site == PublicNovelSite.IHUABEN) {
            require(root.closest("[data-ssr-read=true]") != null) { tr("此章非公开免费正文") }
        }
        val copy = root.clone()
        copy.select("script, style, noscript, #ad, ins, iframe").remove()
        if (rules != null) {
            copy.select("[hidden], [aria-hidden=true], [data-gated=true], .hidden, .sr-only").remove()
            if (site == PublicNovelSite.QUANBEN) {
                copy.select("[style], .is-hidden, .visually-hidden").filterNot(::managedNovelVisible).forEach { it.remove() }
                copy.select("img").forEach { image ->
                    val raw = image.attr("data-original").ifBlank { image.attr("data-src") }.ifBlank { image.attr("src") }
                    val route = managedNovelSameOriginAsset(baseUrl, url, raw)
                    if (route == null) image.remove() else image.removeAttr("data-original").removeAttr("data-src").attr("src", route)
                }
            } else if (!keepSfNative) {
                copy.select("img").filterNot { image ->
                    val imageUrl = image.absUrl("data-original").ifBlank { image.absUrl("data-src") }.ifBlank { image.absUrl("src") }
                    imageUrl.toHttpUrlOrNull()?.let { it.isHttps && it.host == baseUrl.host && it.port == 443 &&
                        it.username.isEmpty() && it.password.isEmpty() } == true
                }.forEach { it.remove() }
            }
        }
        if (site == PublicNovelSite.IHUABEN) copy.select(".avatar, .num, .passage-cosplay-preview").remove()
        require(copy.select("canvas, video, audio").isEmpty()) { tr("章节包含尚不支持的正文格式，未生成残缺下载") }
        val hadSvg = copy.select("svg").isNotEmpty()
        if (hadSvg) copy.select("svg").remove()
        cleanNovelMarkup(copy)
        val parts = extractParts(copy).filterNot {
            continues && it is NovelPart.Text && continuationNotice.matches(it.value)
        }
        require(!hadSvg || parts.any { it is NovelPart.Text && it.value.isNotBlank() }) {
            tr("章节包含尚不支持的正文格式，未生成残缺下载")
        }
        require(parts.isNotEmpty()) { tr("源站章节为空") }
        // Do not silently accept a teaser in place of a chapter.
        val text = parts.filterIsInstance<NovelPart.Text>().joinToString("\n") { it.value }
        require(!hasMissingNovelContent(text) && listOf("请登录后阅读", "請登入後閱讀", "购买本章", "購買本章", "本章未完").none { text.contains(it) }) {
            "章节未完整公开，下载已停止"
        }
        return parts
    }
    override suspend fun getChapterContent(chapterId: String) = result {
        val parts = chapterParts(chapterId)
        val blocks = parts.map { part ->
            when (part) {
                is NovelPart.Text -> NovelChapterBlock(text = part.value, isHeading = part.isHeading)
                is NovelPart.Image -> NovelChapterBlock(imageUrl = part.url, headers = getCoverHeaders(part.url))
            }
        }
        NovelChapterContent(parts.filterIsInstance<NovelPart.Text>().joinToString("\n\n") { it.value }, blocks)
    }

    override suspend fun getChapterText(chapterId: String) = result {
        chapterParts(chapterId).joinToString("\n\n") { when (it) {
            is NovelPart.Text -> it.value
            is NovelPart.Image -> "[插图] ${it.url}"
        } }
    }
    override suspend fun getDownloadInfo(bookId: String) = result {
        validId(bookId)
        DownloadInfo(bookUrl(bookId).newBuilder().fragment("ciallo-public-epub-v1").build().toString(), "$bookId.epub", "epub")
    }
    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> = SourceResult.Error(SourceException.ParseError(tr("请使用小说阅读器")))
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true

    companion object {
        private const val QUANBEN_CIPHER_TABLE = "PXhw7UT1B0a9kQDKZsjIASmOezxYG4CHo5Jyfg2b8FLpEvRr3WtVnlqMidu6cN"

        internal fun quanbenEncodeCallback(callback: String): String = buildString(callback.length * 3) {
            val len = QUANBEN_CIPHER_TABLE.length
            callback.forEachIndexed { i, c ->
                val idx = QUANBEN_CIPHER_TABLE.indexOf(c)
                val mapped = if (idx == -1) c else QUANBEN_CIPHER_TABLE[(idx + 3) % len]
                append(QUANBEN_CIPHER_TABLE[(i * 7 + 1) % len])
                append(mapped)
                append(QUANBEN_CIPHER_TABLE[(i * 11 + 5) % len])
            }
        }
    }
}

internal sealed class NovelPart {
    data class Text(val value: String, val isHeading: Boolean = false) : NovelPart()
    data class Image(val url: String) : NovelPart()
}

/** Walk text nodes and line boundaries, preserving inline spans, Unicode and illustration order. */
internal fun extractParts(root: Element): List<NovelPart> {
    val parts = mutableListOf<NovelPart>()
    val line = StringBuilder()
    fun flush() {
        SourceBodyNormalizer.normalizeBlock(line.toString()).takeIf { it.isNotEmpty() }?.let { parts += NovelPart.Text(it) }
        line.setLength(0)
    }
    fun walk(node: Node) {
        when (node) {
            is TextNode -> line.append(node.wholeText)
            is Element -> when (node.normalName()) {
                "pre", "code" -> {
                    flush()
                    SourceBodyNormalizer.decodeText(node.wholeText()).trim().takeIf { it.isNotEmpty() }
                        ?.let { parts += NovelPart.Text(it) }
                }
                "br" -> flush()
                "img" -> {
                    flush()
                    val url = node.absUrl("data-original").ifBlank { node.absUrl("data-src") }.ifBlank { node.absUrl("src") }
                    require(url.startsWith("https://") || url.startsWith("http://")) { tr("插图地址不可用") }
                    parts += NovelPart.Image(url)
                }
                else -> {
                    if (node.isBlock) flush()
                    node.childNodes().forEach(::walk)
                    if (node.isBlock) flush()
                }
            }
        }
    }
    walk(root); flush()
    return parts
}

private val consecutiveDamage = Regex("""[\uFFFD\uE000-\uF8FF]{2}""")

internal fun validateParts(parts: List<NovelPart>) {
    require(parts.isNotEmpty()) { tr("源站章节为空") }
    val body = parts.filterIsInstance<NovelPart.Text>().joinToString("\n") { it.value }
    require(body.none { it.code < 32 && !it.isWhitespace() }) { "正文包含无效控制字符" }
    // A single missing glyph in otherwise readable text should not reject the entire book.
    val damaged = body.count { it == '\uFFFD' || it in '\uE000'..'\uF8FF' }
    require(damaged == 0 || (damaged <= maxOf(1, body.length / 200) &&
        body.count(Char::isLetterOrDigit) >= 16 && !consecutiveDamage.containsMatchIn(body))) {
        "本章存在大量缺字或无法识别的字形，请重试或更换书源"
    }
}
