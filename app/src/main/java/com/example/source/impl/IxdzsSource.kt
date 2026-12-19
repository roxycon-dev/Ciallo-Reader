package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.source.*
import com.example.source.js.JsSourceProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry

/** Search, online chapter reading, and main-host EPUB assembly from public guest HTML/JSON. */
class IxdzsSource(
    context: Context,
    private val baseUrl: HttpUrl = "https://ixdzs8.com/".toHttpUrl(),
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {
    override val id = SOURCE_ID
    override val name = "爱下电子书"
    override suspend fun getShareUrl(bookId: String): String = bookUrl(bookId).toString()
    override suspend fun getCoverHeaders(url: String) = mapOf("Referer" to baseUrl.toString())
    override val capabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = true,
        supportEbook = true,
        supportOnlineText = true
    )
    private val appContext: Context = context.applicationContext
    private val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build())
    private data class Detail(val at: Long, val book: SearchBook)
    private data class CacheKey(val id: String, val rules: ManagedNativeNovel?)
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    // Repository profiles use only the ordinary anonymous public site. They cannot use the
    // preexisting legacy credential/challenge compatibility transport, even on error.
    private val managedHttp by lazy { ManagedNativeNovelTransport(setOf(baseUrl.host), client, userAgent = USER_AGENT) }
    private suspend fun publicPage(url: HttpUrl, rules: ManagedNativeNovel?) =
        if (rules == null) page(url) else managedHttp.html(url)
    private val cache = LruCache<CacheKey, Detail>(16)
    private val mutex = Mutex()

    /** 站点 __cn_v 门会按客户端 IP 重算（不再是固定值）；从挑战页脚本推出后整条链复用。 */
    @Volatile
    private var challengeCookie: String? = null

    private fun bookUrl(bookId: String): HttpUrl {
        require(bookId.matches(Regex("[1-9][0-9]{0,8}"))) { tr("无效的网文书籍标识") }
        return baseUrl.newBuilder().addPathSegment("read").addPathSegment(bookId).addPathSegment("").build()
    }

    internal fun bookIdFromDownloadUrl(url: HttpUrl): String {
        require(url.fragment == EPUB_MARKER) { tr("爱下电子书下载标识无效") }
        val match = Regex("^/read/([1-9][0-9]{0,8})/?$").matchEntire(url.encodedPath)
            ?: error(tr("爱下电子书下载地址无效"))
        return match.groupValues[1]
    }

    private fun cookieHeaderFor(url: HttpUrl): String {
        val storedCookie = runCatching {
            com.example.source.js.JsCookieJar.cookieHeader(appContext, url.toString())
        }.getOrNull()
        return listOf(challengeCookie ?: CN_COOKIE, storedCookie.orEmpty().trim())
            .filter { it.isNotBlank() }
            .joinToString("; ")
    }

    private suspend fun page(url: HttpUrl): org.jsoup.nodes.Document {
        // 2026-11-20 实测：ixdzs8.com 的 Tengine WAF 按 UA 拦截——所有 Chrome/Mozilla
        // 浏览器 UA 一律 403，而非浏览器 UA（curl/okhttp/自定义）返回 200。同时详情/
        // 阅读页有 __cn_v JS Cookie 门，站点脚本固定写 `(882654).toString(36)+
        // "_"+(1583867302136).toString(36)` = "ix26_k7m9p3w8"，执行后 reload 放行。
        // 故用非浏览器 UA + 该固定 Cookie 直取；不再用浏览器 UA（那正是被拦的根因）。
        fun request() = Request.Builder().url(url).header("Referer", baseUrl.toString())
            .header("User-Agent", USER_AGENT)
            .header("Cookie", cookieHeaderFor(url))
            .build()
        suspend fun fetchOnce(): org.jsoup.nodes.Document {
            var code = 0
            var html = ""
            for (round in 0..1) {
                val response = http.newCall(request()).executeCancellable()
                code = response.code
                html = response.use { it.readNovelHtml() }
                val challenge = code in 200..299 && (html.contains("<title>Loading...</title>", ignoreCase = true) ||
                    html.contains("__cn_v="))
                if (challenge) {
                    val derived = challengeCookieFrom(html)
                    if (derived != null && derived != challengeCookie) {
                        challengeCookie = derived
                        if (round == 0) continue
                    }
                }
                break
            }
            val blocked = code !in 200..299 || SourceResponse.problem(html) != null ||
                html.contains("<title>Loading...</title>", ignoreCase = true)
            if (!blocked) return Jsoup.parse(html, url.toString())
            // 兜底：真实 WebView 执行站点 JS 拿 Cookie（同样用非浏览器 UA，避免 Tengine 403）。
            val webHtml = com.example.source.js.WebViewPageLoader.loadHtml(appContext, url.toString(), USER_AGENT)
            if (webHtml != null && SourceResponse.problem(webHtml) == null &&
                !webHtml.contains("<title>Loading...</title>", ignoreCase = true)) {
                return Jsoup.parse(webHtml, url.toString())
            }
            if (code !in 200..299) {
                throw SourceException.NetworkError("爱下电子书返回 HTTP $code（站点拦截，请稍后重试或检查网络）")
            }
            SourceResponse.problem(html)?.let { throw SourceException.ParseError(it) }
            throw SourceException.ParseError(tr("爱下电子书页面未就绪（Cookie 门），请稍后重试"))
        }
        return guestNovelIoRetry { fetchOnce() }
    }

    private suspend fun detail(bookId: String, fresh: Boolean = false): Detail = mutex.withLock {
        val rules = rules()?.forOperation("detail")
        val key = CacheKey(bookId, rules)
        cache[key]?.takeIf { !fresh && SystemClock.elapsedRealtime() - it.at < 60_000 } ?: run {
            val doc = publicPage(bookUrl(bookId), rules)
            val title = (doc.managedValue(rules, "detailTitle") ?: doc.selectFirst(".novel h1")?.text()).orEmpty()
            require(title.isNotBlank()) { tr("未找到小说详情，站点可能暂时不可用") }
            val info = doc.selectFirst(".n-text") ?: error(tr("未找到小说详情，站点可能暂时不可用"))
            val latest = info.select("p").firstOrNull { it.text().startsWith("最新:") }?.text().orEmpty()
            val updated = info.select("p").firstOrNull { it.text().startsWith("更新:") }?.text().orEmpty()
            val synopsis = doc.managedValue(rules, "detailSynopsis") ?: doc.selectFirst("#intro")?.text()
            val book = SearchBook(bookId, id, title, (doc.managedValue(rules, "detailAuthor")
                ?: info.selectFirst(".bauthor")?.text()).orEmpty(),
                cover = if (rules == null) doc.selectFirst(".n-img img[src]")?.absUrl("src") else null,
                format = "epub", language = "中文",
                description = tr("支持在线阅读与主站逐章打包 EPUB 离线下载。\n") +
                    "$latest\n$updated\n\n" + synopsis.orEmpty(),
                novelInfo = NovelInfo(synopsis = synopsis,
                    status = info.selectFirst(".lz")?.text(), category = info.selectFirst(".nsort")?.text(),
                    wordCount = info.selectFirst(".nsize")?.text(), latestChapter = latest.removePrefix("最新:").takeIf(String::isNotBlank),
                    updatedAt = updated.removePrefix("更新:").takeIf(String::isNotBlank),
                    tags = doc.select(".tags a").map { it.text() }, translation = "中文网文",
                    notice = "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"))
            Detail(SystemClock.elapsedRealtime(), book).also { cache.put(key, it) }
        }
    }
    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(tr("网文源连接失败，请稍后重试"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "网文页面解析失败")) }
    }
    override suspend fun search(keyword: String) = result {
        if (keyword.isBlank()) return@result emptyList<SearchBook>()
        val rules = rules()?.forOperation("search")
        val url = baseUrl.newBuilder().addPathSegment("bsearch").useNativePath(rules, "searchPath")
            .addQueryParameter(rules?.get("searchParam") ?: "q", keyword.trim()).build()
        val doc = try {
            publicPage(url, rules)
        } catch (e: SourceException.NetworkError) {
            if (e.errorMsg != "Native novel HTTP 403" || !isOfficialIxdzsSearch(url)) throw e
            throw SourceException.NetworkError(tr("爱下电子书拒绝了应用的搜索请求（HTTP 403）。可在浏览器打开原站查看。"),
                websiteAction = SourceWebsiteAction(url.toString(), tr("在浏览器打开原站")))
        }
        doc.select(rules?.get("searchCards") ?: ".l-info").mapNotNull { info ->
            val link = info.selectFirst(rules?.get("searchTitle") ?: "h3.bname a[href]") ?: return@mapNotNull null
            if (rules != null && (!managedNovelVisible(info) || !managedNovelVisible(link))) return@mapNotNull null
            val url = baseUrl.resolve(link.attr("href")) ?: return@mapNotNull null
            val bookId = Regex("^/read/([1-9][0-9]{0,8})/$").matchEntire(url.encodedPath)?.groupValues?.get(1)
                ?: return@mapNotNull null
            if (url.host != baseUrl.host || link.text().isBlank() || (rules != null &&
                    (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                        url.query != null || url.fragment != null))) return@mapNotNull null
            val synopsis = info.managedValue(rules, "searchSynopsis") ?: info.selectFirst(".l-p2")?.text()
            SearchBook(bookId, id, link.text(), (info.managedValue(rules, "searchAuthor")
                ?: info.selectFirst(".bauthor")?.text()).orEmpty(),
                cover = if (rules == null) info.parent()?.parent()?.selectFirst("img[src]")?.absUrl("src") else null, format = "epub", language = "中文",
                description = tr("支持在线阅读与主站逐章打包 EPUB 离线下载。\n") +
                    info.selectFirst(".l-last")?.text().orEmpty() + "\n\n" + synopsis.orEmpty(),
                novelInfo = NovelInfo(synopsis = synopsis,
                    status = info.selectFirst(".lz")?.text(), category = info.selectFirst(".nsort")?.text(),
                    latestChapter = info.selectFirst(".l-last a")?.text(),
                    translation = "中文网文", notice = "支持在线阅读与主站逐章打包 EPUB 离线下载。"))
        }.distinctBy { it.id }
    }
    private fun discoverBook(url: HttpUrl): String? =
        if (url.host == baseUrl.host) Regex("^/read/([1-9][0-9]{0,8})/$").matchEntire(url.encodedPath)?.groupValues?.get(1) else null
    private val discovery by lazy { HtmlNovelDiscovery(id, baseUrl, ::page, ::discoverBook, format = "epub") }
    private val managedDiscovery by lazy {
        HtmlNovelDiscovery(id, baseUrl, { managedHttp.html(it) }, ::discoverBook, format = "epub",
            fetchManaged = { url, json ->
                require(!json) { "Unexpected Ixdzs discovery response" }
                managedHttp.html(url)
            })
    }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = result {
        val profile = rules()
        (if (profile == null) discovery else managedDiscovery).catalog(profile?.forOperation("discover"))
    }
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result {
        val profile = rules()
        (if (profile == null) discovery else managedDiscovery).discover(query, profile?.forOperation("discover"))
    }

    override suspend fun getDetail(bookId: String) = result { detail(bookId).book }
    override suspend fun refreshNovelDetail(bookId: String) = result { detail(bookId, fresh = true).book }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = result { chapters(bookId) }

    internal suspend fun chapters(bookId: String): List<ComicChapter> {
        val rules = rules()?.forOperation("catalog", "chapter")
        bookUrl(bookId)
        val clistUrl = baseUrl.newBuilder().addPathSegments("novel/clist/").build()
        // This preexisting read-only POST has a fixed App-owned path and exact form shape.
        // Only reply fields are configurable; repository rules cannot change this method or route.
        val form = FormBody.Builder().add("bid", bookId).build()
        val json = if (rules != null) managedHttp.json(clistUrl, form) else guestNovelIoRetry {
            val request = Request.Builder()
                .url(clistUrl)
                .header("Referer", baseUrl.toString())
                .header("User-Agent", USER_AGENT)
                .header("Cookie", cookieHeaderFor(clistUrl))
                .post(form)
                .build()
            http.newCall(request).executeCancellable().use { response ->
                if (!response.isSuccessful) {
                    throw SourceException.NetworkError("爱下电子书目录返回 HTTP ${response.code}")
                }
                val raw = response.readSourceText(8 * 1024 * 1024)
                SourceResponse.jsonObject(raw)
            }
        }
        require(json.optInt("rs", -1) == 200) { tr("爱下电子书目录接口不可用，请稍后重试") }
        val items = json.optJSONArray(rules?.get("catalogListKey") ?: "data") ?: error(tr("爱下电子书未返回章节目录"))
        val chapters = linkedMapOf<String, ComicChapter>()
        var currentVolume: String? = null
        val positiveInt = Regex("^[1-9][0-9]*$")
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val ctype = item.optString("ctype", "0").trim()
            val title = item.optString(rules?.get("chapterTitleKey") ?: "title").trim()
            val orderNum = item.optString("ordernum").trim()
            if (ctype != "0" || !positiveInt.matches(orderNum)) {
                if (title.isNotBlank()) currentVolume = title
                continue
            }
            if (title.isBlank()) continue
            val chapterId = "$bookId/p$orderNum"
            chapters.putIfAbsent(
                chapterId,
                ComicChapter(
                    id = chapterId,
                    title = title,
                    volume = currentVolume,
                    order = orderNum.toFloat()
                )
            )
        }
        require(chapters.size in 1..30_000) { tr("爱下电子书章节目录为空或数量异常") }
        return chapters.values.sortedBy { it.order }
    }

    internal suspend fun chapterParts(chapterId: String): List<NovelPart> {
        val match = Regex("^([1-9][0-9]{0,8})/p([1-9][0-9]{0,7})$").matchEntire(chapterId.trim())
            ?: throw SourceException.ParseError(tr("爱下电子书章节标识无效"))
        val bookId = match.groupValues[1]
        val orderNum = match.groupValues[2]
        val chapterUrl = baseUrl.newBuilder()
            .addPathSegment("read")
            .addPathSegment(bookId)
            .addPathSegment("p$orderNum.html")
            .build()
        val rules = rules()?.forOperation("reader")
        val doc = publicPage(chapterUrl, rules)
        val root = (if (rules?.get("reader") != null) doc.managedNode(rules, "reader")
            else doc.selectFirst(".page-content section, article section, section") ?: doc.selectFirst("article"))
            ?: error(tr("爱下电子书未返回可读章节正文"))
        val copy = root.clone()
        copy.select("script, style, noscript, ins, iframe, .ad, .ads, h1, h2, h3").remove()
        if (rules != null) copy.select("[hidden], [aria-hidden=true], [data-gated=true], .hidden, .sr-only").remove()
        cleanNovelMarkup(copy)
        val parts = extractParts(copy).filterIsInstance<NovelPart.Text>()
        validateParts(parts)
        val joined = parts.joinToString("\n") { it.value }
        require(!hasMissingNovelContent(joined)) { tr("章节正文不完整或正在维护，未保存残缺内容") }
        return parts
    }

    override suspend fun getChapterText(chapterId: String): SourceResult<String> = result {
        chapterParts(chapterId).filterIsInstance<NovelPart.Text>().joinToString("\n\n") { it.value }
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("爱下电子书是文字小说源，请使用小说阅读器")))

    override suspend fun getDownloadInfo(bookId: String) = result {
        val data = detail(bookId)
        val safeTitle = data.book.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { bookId }
        DownloadInfo(
            url = bookUrl(bookId).newBuilder().fragment(EPUB_MARKER).build().toString(),
            fileName = "$safeTitle.epub",
            format = "epub",
            referer = baseUrl.toString()
        )
    }
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true

    /**
     * 挑战页内联脚本形如：
     * `document.cookie="__cn_v=<出口IP>"+"_"+s` + `var s=(1449873).toString(36)+(1195).toString(36)`。
     * 不执行页面脚本，只按同一算法算 Cookie；任一格式不匹配则交给 WebView 兜底。
     */
    private fun challengeCookieFrom(html: String): String? {
        if (!html.contains("__cn_v=")) return null
        val prefix = Regex("""document\.cookie\s*=\s*"__cn_v=([^"]+)"\s*\+\s*"_"\s*\+\s*s""")
            .find(html)?.groupValues?.get(1) ?: return null
        val parts = Regex("""(?:var|let|const)\s+s\s*=\s*\(\s*(\d+)\s*\)\.toString\(36\)\s*\+\s*\(\s*(\d+)\s*\)\.toString\(36\)""")
            .find(html) ?: return null
        val suffix = java.lang.Long.toString(parts.groupValues[1].toLong(), 36) +
            java.lang.Long.toString(parts.groupValues[2].toLong(), 36)
        return "__cn_v=${prefix}_$suffix"
    }

    companion object {
        const val SOURCE_ID = "ixdzs8"
        const val EPUB_MARKER = "ciallo-ixdzs-epub-v1"
        private const val USER_AGENT = "EASYREADER/1.6 (+Android Reader)"
        private const val CN_COOKIE = "__cn_v=ix26_k7m9p3w8"
    }
}

internal fun isOfficialIxdzsSearch(url: HttpUrl): Boolean =
    url.isHttps && url.host == "ixdzs8.com" && url.port == 443 && url.username.isEmpty() &&
        url.password.isEmpty() && url.fragment == null && url.encodedPath == "/bsearch" &&
        url.queryParameterNames == setOf("q") && url.queryParameterValues("q").singleOrNull()?.isNotBlank() == true
