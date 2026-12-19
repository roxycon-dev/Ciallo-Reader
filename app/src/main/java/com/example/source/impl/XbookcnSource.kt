package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.util.LruCache
import com.example.data.readImportBytes
import com.example.source.AuthenticationState
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceBodyNormalizer
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResponse
import com.example.source.SourceResult
import com.example.source.UpdatableNovelSource
import com.example.source.executeCancellable
import com.example.source.js.JsSourceProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.concurrent.TimeUnit
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry

/**
 * 书阁（xbookcn.app）—— po18 系中文成人小说站。
 *
 * 站点是 React Router 服务端渲染：搜索 `/search?q=`、详情 `/book/{id}`、正文
 * `/book/{id}/{n}` 都能直接拿完整 HTML，不需要 JS 运行时，也没有付费墙。
 * 作品 id 是 12 位十六进制；`/book/{id}` 会 302 到带 slug 的规范地址，
 * 因此书源只保存 id，标题改了也不影响旧记录。
 */
class XbookcnSource(
    context: Context,
    private val baseUrl: String = BASE_URL,
    client: OkHttpClient? = null
) : ComicSource, UpdatableNovelSource {

    override val id: String = SOURCE_ID
    override val name: String = "书阁"

    // 纯文字站：在线阅读与整本 EPUB 下载都可用，没有图片章节。
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = true,
        supportEbook = true,
        supportOnlineText = true
    )

    private val appContext: Context = context.applicationContext
    private val browserSessionEnabled = client == null
    private val verificationPrefs = appContext.getSharedPreferences("js_source_website_verification", Context.MODE_PRIVATE)

    private val http: OkHttpClient = client ?: JsSourceProxy.failoverClient(
        context.applicationContext,
        com.example.source.SharedHttpTransport.builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    )

    /** 详情与目录通常连续调用，60 秒内复用同一页 HTML。 */
    private val pageCache = LruCache<String, Pair<Long, String>>(8)

    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private val managedHome by lazy {
        val url = (baseUrl.trimEnd('/') + "/").toHttpUrl()
        require(url.isHttps && url.host == SOURCE_HOST && url.port == 443 && url.encodedPath == "/" &&
            url.query == null && url.fragment == null && url.username.isEmpty() && url.password.isEmpty()) {
            "Unexpected governed Xbookcn origin"
        }
        url
    }
    private val managedHttp by lazy { ManagedNativeNovelTransport(setOf(managedHome.host), client) }
    private suspend fun managedPage(url: HttpUrl): org.jsoup.nodes.Document {
        // The rules still select same-origin routes. Reuse the user's session on that origin
        // after an explicit verification, including when the source requires a site account.
        val doc = if (browserSessionEnabled && isLoggedIn()) {
            val path = url.encodedPath + url.encodedQuery?.let { "?$it" }.orEmpty()
            Jsoup.parse(fetchHtml(path), url.toString())
        } else managedHttp.html(url)
        require(doc.selectFirst("#age-verification, .age-confirmation, [data-age-verification=true]") == null) {
            "Xbookcn requires reader verification"
        }
        return doc
    }

    override suspend fun getShareUrl(bookId: String): String = bookUrl(bookId)

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = result {
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList()
        val active = rules()
        val html = if (active == null) {
            val path = "/search?q=" + java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            fetchHtml(path)
        } else {
            val url = managedHome.newBuilder().addPathSegment("search").useNativePath(active, "searchPath")
                .addQueryParameter(active.get("searchParam") ?: "q", query).build()
            managedPage(url).outerHtml()
        }
        XbookcnParser.books(html, id, active)
    }

    private val discovery by lazy {
        val home = (baseUrl.trimEnd('/') + "/").toHttpUrl()
        HtmlNovelDiscovery(id, home, { url ->
            Jsoup.parse(fetchHtml(url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")), url.toString())
        }, { url -> Regex("^/book/([0-9a-f]{6,16})(?:-[^/]+)?/?$").matchEntire(url.encodedPath)?.groupValues?.get(1) })
    }
    private val managedDiscovery by lazy {
        HtmlNovelDiscovery(id, managedHome, ::managedPage, { url ->
            Regex("^/book/([0-9a-f]{6,16})(?:-[^/?#]+)?/?$").matchEntire(url.encodedPath)?.groupValues?.get(1)
        }, fetchManaged = { url, json ->
            require(!json) { "Unexpected Xbookcn discovery response" }
            // Configured routes must not receive the user's verified browser session.
            managedHttp.html(url)
        })
    }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = result {
        val active = rules()
        (if (active == null) discovery else managedDiscovery).catalog(active?.forOperation("discover"))
    }
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result {
        val active = rules()
        (if (active == null) discovery else managedDiscovery).discover(query, active?.forOperation("discover"))
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = result {
        val active = rules()
        XbookcnParser.detail(fetchBook(bookId, active), bookId, id, active)
    }

    override suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook> = getDetail(bookId)

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = result {
        val active = rules()
        XbookcnParser.chapters(fetchBook(bookId, active), bookId, active).also {
            if (active != null) require(it.isNotEmpty()) { "Xbookcn public catalogue is empty" }
        }
    }

    override suspend fun getChapterText(chapterId: String): SourceResult<String> = result {
        val (bookId, number) = parseChapterId(chapterId)
        val active = rules()
        val path = "/book/$bookId/$number"
        val html = if (active == null) fetchHtml(path) else managedPage(requireNotNull(managedHome.resolve(path))).outerHtml()
        XbookcnParser.chapterText(html, active)
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("书阁是文字小说源，请使用小说阅读器")))

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = result {
        requireBookId(bookId)
        val active = rules()
        val title = if (active != null) {
            val html = fetchBook(bookId, active)
            require(XbookcnParser.chapters(html, bookId, active).isNotEmpty()) { "Xbookcn public catalogue is empty" }
            XbookcnParser.detail(html, bookId, id, active).title
        } else try {
            XbookcnParser.detail(fetchBook(bookId, null), bookId, id).title
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            bookId
        }
        val fileName = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { bookId }
        DownloadInfo(
            url = "$baseUrl/book/$bookId#$EPUB_MARKER",
            fileName = "$fileName.epub",
            format = "epub",
            referer = if (active == null) "$baseUrl/" else null
        )
    }

    /**
     * 书阁受 Cloudflare managed challenge 保护。自动无头过盾拿到的 cf_clearance
     * 与指纹绑定、无法复用，必须由用户在应用内 WebView 真人过一次盾；过盾后
     * [com.example.source.js.awaitWebsiteVerification] 会把 Cookie 同步进
     * [com.example.source.js.JsCookieJar]，之后的请求（含 fetchHtmlOnce）自动携带。
     * 也支持直接粘贴已在浏览器过盾得到的 cf_clearance Cookie。
     */
    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> =
        withContext(Dispatchers.IO) {
            try {
                val pasted = credential.cookie?.trim().orEmpty()
                if (pasted.isNotBlank()) {
                    val pairs = pasted.split(';').map { it.trim() }.filter { it.contains('=') }
                    if (pairs.isEmpty()) return@withContext SourceResult.Error(
                        SourceException.Unknown(tr("Cookie 格式无效，请粘贴完整的 cf_clearance Cookie"))
                    )
                    com.example.source.js.JsCookieJar.saveCookiePairs(appContext, SOURCE_HOST, pairs)
                    // 清掉失败冷却与缓存，立刻用新 Cookie 验证一次
                    com.example.source.js.CfWebViewSolver.resetCooldown(SOURCE_HOST)
                    pageCache.evictAll()
                    val ok = try {
                        val html = fetchHtml(VERIFICATION_PATH)
                        Jsoup.parse(html).selectFirst("#search-books") != null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (ok) SourceResult.Success(true) else SourceResult.Error(
                        SourceException.Unknown(tr("Cookie 校验失败，请确认是从本设备浏览器过盾后复制的 cf_clearance"))
                    )
                } else {
                    // 无 Cookie：打开内置浏览器让用户真人过盾（成功即同步 Cookie）
                    val ua = android.webkit.WebSettings.getDefaultUserAgent(appContext)
                    val verified = com.example.source.js.awaitWebsiteVerification(
                        "$baseUrl$VERIFICATION_PATH", ua
                    )
                    if (!verified) SourceResult.Error(SourceException.Unknown(tr("站点验证未完成")))
                    else {
                        // 记住验证 WebView 的 UA，后续 OkHttp 请求沿用，保证 cf_clearance 有效
                        saveVerifiedUserAgent(ua)
                        com.example.source.js.CfWebViewSolver.resetCooldown(SOURCE_HOST)
                        pageCache.evictAll()
                        SourceResult.Success(true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SourceResult.Error(SourceException.Unknown(e.message ?: tr("站点验证失败"), e))
            }
        }

    override suspend fun logout() {
        com.example.source.js.JsCookieJar.clear(appContext, SOURCE_HOST)
        verificationPrefs.edit().remove("xbookcn_user_agent").apply()
        pageCache.evictAll()
    }

    override suspend fun isLoggedIn(): Boolean {
        val cookie = com.example.source.js.JsCookieJar.cookieHeader(appContext, baseUrl)
        return verificationPrefs.contains("xbookcn_user_agent") || cookie.contains("cf_clearance=")
    }

    override suspend fun getAuthenticationState(): AuthenticationState =
        if (isLoggedIn()) AuthenticationState.Authenticated else AuthenticationState.Required

    private suspend fun fetchBook(bookId: String, active: ManagedNativeNovel?): String {
        requireBookId(bookId)
        if (active != null) {
            return managedPage(managedHome.newBuilder().addPathSegment("book").addPathSegment(bookId).build()).outerHtml()
        }
        val now = System.currentTimeMillis()
        pageCache.get(bookId)?.takeIf { now - it.first < 60_000 }?.let { return it.second }
        return fetchHtml("/book/$bookId").also { pageCache.put(bookId, now to it) }
    }

    private suspend fun fetchHtml(path: String): String {
        var last: Exception? = null
        // 幂等 GET：TLS/连接抖动与 429/5xx 有界重试一次，404 与解析失败不重试。
        for (attempt in 0..1) {
            try {
                return fetchHtmlOnce(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException.BookNotFound) {
                throw e
            } catch (e: Exception) {
                last = e
                val retryable = e is java.io.IOException
                if (!retryable || attempt == 1) {
                    if (e is RetryableStatus) {
                        throw SourceException.NetworkError("书阁返回 HTTP ${e.code}")
                    }
                    throw e
                }
                kotlinx.coroutines.delay(800)
            }
        }
        throw last ?: SourceException.NetworkError(tr("书阁请求失败"))
    }

    private class RetryableStatus(val code: Int) : java.io.IOException("书阁返回 HTTP $code")

    private suspend fun fetchHtmlOnce(path: String): String = withContext(Dispatchers.IO) {
        require(path.startsWith("/")) { tr("书源内部路径无效") }
        val url = (baseUrl + path).toHttpUrl()

        fun buildRequest(cookie: String?): Request {
            // 2026-12 实测：OkHttp(HTTP/2) 同时伪造 Sec-Ch-Ua-* / Sec-Fetch-* / Upgrade-Insecure-Requests
            // 时，Cloudflare managed challenge 会直接 403（cf-mitigated: challenge），连公开详情/正文页
            // 也一起拦；去掉这组浏览器专用头后同一 H2 请求返回 200 正常页面。UA 仍按验证 WebView 的
            // 记录固定，保证有 cf_clearance 时 UA 与过盾环境一致。
            val ua = currentUserAgent()
            return Request.Builder().url(url)
                .header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .header("Referer", "$baseUrl/")
                .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }
                .build()
        }

        // 403/503 也可能是 Cloudflare 挑战页：必须先拿到响应体交给 blockedReason 判定，
        // 不能像旧实现那样非 2xx 直接抛错（那样 WebView 过盾永远没机会触发）。
        fun readBody(response: okhttp3.Response): Pair<Int, String> = response.use { res ->
            if (res.code == 404) throw SourceException.BookNotFound
            if (res.request.url.host != url.host) {
                throw SourceException.NetworkError(tr("书阁跳转到了站外地址"))
            }
            if (res.request.url.pathSegments.firstOrNull() in setOf("login", "register")) {
                throw SourceException.LoginRequired
            }
            val body = res.body?.byteStream()?.use { it.readImportBytes(8 * 1024 * 1024).toString(Charsets.UTF_8) }
                ?: throw java.io.IOException(tr("书阁返回空页面"))
            res.code to body
        }

        fun statusProblem(code: Int, html: String): String? {
            val problem = blockedReason(html)
            if (problem != null) return problem
            if (code in 200..299) return null
            if (code == 429 || code >= 500) throw RetryableStatus(code)
            throw SourceException.NetworkError("书阁返回 HTTP $code")
        }

        // 已过盾的 Cookie 持久携带，避免每个请求都重新触发挑战。
        // 同时合并 App 内 WebView 的 CookieManager：只要任何界面（含验证入口/内置浏览器）
        // 访问过本站并过盾，cf_clearance 就能直接复用。
        val jarCookie = com.example.source.js.JsCookieJar.cookieHeader(appContext, url.toString())
        val webViewCookie = runCatching {
            android.webkit.CookieManager.getInstance().getCookie(url.toString())
        }.getOrNull().orEmpty()
        val storedCookie = com.example.source.js.JsCookieJar.mergeHeaders(jarCookie, webViewCookie)
        var (code, html) = readBody(http.newCall(buildRequest(storedCookie.ifBlank { null })).executeCancellable())
        var problem = statusProblem(code, html)
        if (problem != null) {
            // 遇 Cloudflare 挑战：自动用无头 WebView 过一次盾，用户无感。
            // 真机上 WebView 用真实设备 IP + 真实 Chromium 指纹，managed challenge 通常
            // 5–20 秒自动通过（本机因出口为数据中心 IP 无法验证，属环境差异）。
            // UA 必须与后续请求一致，否则 cf_clearance 会被拒收：首次过盾用 WebView
            // 默认 UA，成功后固化给 OkHttp。
            val hasClearance = storedCookie.contains("cf_clearance=")
            val solveUa = if (hasClearance) currentUserAgent()
            else android.webkit.WebSettings.getDefaultUserAgent(appContext)
            val solved = runCatching {
                com.example.source.js.CfWebViewSolver.solveAndSync(
                    appContext, url.toString(), solveUa, timeoutMs = 45_000
                )
            }.getOrDefault(false)
            if (solved) {
                if (!hasClearance && currentUserAgent() != solveUa) saveVerifiedUserAgent(solveUa)
                val cookie = com.example.source.js.JsCookieJar.cookieHeader(appContext, url.toString())
                if (cookie.isNotBlank()) {
                    val retry = readBody(http.newCall(buildRequest(cookie)).executeCancellable())
                    code = retry.first
                    html = retry.second
                    problem = statusProblem(code, html)
                }
            }
        }
        problem?.let {
            // 自动过盾仍失败：给出可执行提示（不强制手动验证）。solver 自带 5 分钟冷却，
            // 冷却期内不会反复白等，用户稍后重试或检查网络即可。
            throw SourceException.ParseError(
                tr("书阁站点验证未自动通过，请检查网络后重试；若持续失败，可在书源管理打开「书阁」的验证入口手动完成一次")
            )
        }
        html
    }

    /**
     * 本站正常页面也会被 Cloudflare 注入 `/cdn-cgi/challenge-platform/`，
     * 不能直接用 SourceResponse.problem 判定；先确认页面已有本站结构。
     */
    private fun blockedReason(html: String): String? {
        if (html.isBlank()) return "源站返回空响应，请稍后重试"
        val doc = Jsoup.parse(html)
        val hasContent = doc.selectFirst(
            "article.reading-text, #search-books, main header h1, section ol li a[href*='/book/']"
        ) != null
        if (hasContent) return null
        return SourceResponse.problem(html)
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> =
        withContext(Dispatchers.IO) {
            try {
                SourceResult.Success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                SourceResult.Error(e)
            } catch (e: java.io.IOException) {
                SourceResult.Error(SourceException.NetworkError(tr("书阁连接失败，请稍后重试"), e))
            } catch (e: Exception) {
                SourceResult.Error(SourceException.ParseError(e.message ?: "书阁页面解析失败"))
            }
        }

    private fun bookUrl(bookId: String): String {
        requireBookId(bookId)
        return "$baseUrl/book/$bookId"
    }

    /** 过盾用的 UA 必须与验证 WebView 一致，否则 cf_clearance 会被 CF 拒收。 */
    private fun currentUserAgent(): String =
        verificationPrefs.getString("xbookcn_user_agent", null)?.takeIf { it.isNotBlank() } ?: USER_AGENT

    private fun saveVerifiedUserAgent(ua: String) {
        verificationPrefs.edit().putString("xbookcn_user_agent", ua).apply()
    }

    companion object {
        const val SOURCE_ID = "xbookcn"
        const val EPUB_MARKER = "ciallo-xbookcn-epub-v1"
        private const val BASE_URL = "https://xbookcn.app"
        private const val SOURCE_HOST = "xbookcn.app"
        private const val VERIFICATION_PATH = "/search?q=%E7%9A%84"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        private val BOOK_ID = Regex("^[0-9a-f]{6,16}$")
        private val CHAPTER_ID = Regex("^([0-9a-f]{6,16})/([0-9]{1,7})$")

        internal fun requireBookId(bookId: String) {
            if (!BOOK_ID.matches(bookId)) throw SourceException.ParseError(tr("书阁作品标识无效"))
        }

        internal fun parseChapterId(chapterId: String): Pair<String, Int> {
            val match = CHAPTER_ID.matchEntire(chapterId)
                ?: throw SourceException.ParseError(tr("书阁章节标识无效"))
            val number = match.groupValues[2].toIntOrNull()
            if (number == null || number !in 1..100_000) {
                throw SourceException.ParseError(tr("书阁章节序号无效"))
            }
            return match.groupValues[1] to number
        }
    }
}

/** 站点 HTML 到模型的无网络解析，单独拆出便于回归测试。 */
internal object XbookcnParser {
    private val BOOK_HREF = Regex("""/book/([0-9a-f]{6,16})(?:[-/?#]|$)""")
    private val CHAPTER_HREF = Regex("""/book/([0-9a-f]{6,16})[^/]*/([0-9]{1,7})(?:[?#]|$)""")
    private val MANAGED_BOOK = Regex("^/book/([0-9a-f]{6,16})(?:-[^/?#]+)?/?$")
    private val MANAGED_CHAPTER = Regex("^/book/([0-9a-f]{6,16})(?:-[^/?#]+)?/([0-9]{1,7})$")
    private val CHAPTER_COUNT = Regex("""([0-9]+)\s*章""")
    private val WORD_COUNT = Regex("""([0-9]+(?:\.[0-9]+)?)\s*万字""")
    private val UPDATED_AT = Regex("""([0-9]{4}-[0-9]{2}-[0-9]{2})\s*更新""")

    fun books(html: String, sourceId: String, rules: ManagedNativeNovel? = null): List<SearchBook> {
        val doc = Jsoup.parse(html)
        if (rules != null) requireManagedNovelOpenPage(doc)
        val items = rules?.get("searchCards")?.let { doc.select(it) }
            ?: doc.selectFirst("#search-books")?.select("li") ?: return emptyList()
        val books = mutableListOf<SearchBook>()
        for (item in items) {
            val link = item.selectFirst(rules?.get("searchTitle") ?: "h3 a[href^=/book/]") ?: continue
            if (rules != null && (!managedNovelVisible(item) || !managedNovelVisible(link) || !link.attr("href").startsWith("/book/"))) continue
            val matched = if (rules == null) BOOK_HREF.find(link.attr("href")) else MANAGED_BOOK.matchEntire(link.attr("href"))
            val bookId = matched?.groupValues?.get(1) ?: continue
            val title = link.text().trim()
            if (title.isBlank()) continue
            val paragraphs = item.select("p")
            val author = (item.managedValue(rules, "searchAuthor") ?: paragraphs.getOrNull(0)?.text()?.trim()).orEmpty()
            val intro = item.managedValue(rules, "searchSynopsis") ?: paragraphs.getOrNull(1)?.text()?.trim()?.takeIf { it.isNotBlank() }
            books += SearchBook(
                id = bookId,
                sourceId = sourceId,
                title = title,
                author = author.ifBlank { "未知作者" },
                description = intro,
                format = "epub",
                language = "中文"
            )
        }
        return books.distinctBy { it.id }
    }

    fun detail(html: String, bookId: String, sourceId: String, rules: ManagedNativeNovel? = null): SearchBook {
        val doc = Jsoup.parse(html)
        if (rules != null) requireManagedNovelOpenPage(doc)
        val header = doc.selectFirst("main > header") ?: doc.selectFirst("header") ?: doc
        val title = doc.managedValue(rules, "detailTitle") ?: header.selectFirst("h1")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw SourceException.ParseError(tr("书阁未返回作品标题，页面可能已变化"))
        val author = (doc.managedValue(rules, "detailAuthor")
            ?: header.select("a[href^=/author/]").firstOrNull()?.text()?.trim()).orEmpty()
        val metaText = header.select("p").firstOrNull()?.text().orEmpty()
        val synopsis = doc.managedValue(rules, "detailSynopsis") ?: header.selectFirst("p.mt-3")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: header.select("p").firstOrNull {
                val text = it.text().trim()
                text.length >= 40 && !text.startsWith("标签")
            }?.text()?.trim()
        val tags = header.select("a[href*='/novels?tag=']").map { it.text().trim() }
            .filter { it.isNotBlank() }.distinct()
        val category = header.select("a[href*='/novels?cat=']").map { it.text().trim() }
            .filter { it.isNotBlank() }.distinct()
        val chapterCount = CHAPTER_COUNT.find(metaText)?.groupValues?.get(1)?.toIntOrNull()
        val wordCount = WORD_COUNT.find(metaText)?.groupValues?.get(1)?.let { "$it 万字" }
        val updatedAt = UPDATED_AT.find(metaText)?.groupValues?.get(1)
        val chapters = chapters(html, bookId, rules)
        return SearchBook(
            id = bookId,
            sourceId = sourceId,
            title = title,
            author = author.ifBlank { "未知作者" },
            cover = null,
            description = synopsis,
            format = "epub",
            language = "中文",
            novelInfo = NovelInfo(
                synopsis = synopsis,
                status = null,
                category = category.joinToString("、").takeIf { it.isNotBlank() },
                latestChapter = chapters.lastOrNull()?.title,
                updatedAt = updatedAt,
                chapterCount = chapterCount ?: chapters.size.takeIf { it > 0 },
                wordCount = wordCount,
                tags = tags,
                translation = "中文",
                notice = "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"
            )
        )
    }

    fun chapters(html: String, bookId: String, rules: ManagedNativeNovel? = null): List<ComicChapter> {
        val doc = Jsoup.parse(html)
        if (rules != null) requireManagedNovelOpenPage(doc)
        val links = rules?.get("catalog")?.let { doc.select(it) } ?: doc.select("section").firstOrNull { section ->
            section.selectFirst("h2")?.text()?.trim()?.startsWith("目录") == true
        }?.select("ol li a[href*=/book/]") ?: return emptyList()
        val chapters = mutableListOf<ComicChapter>()
        for (link in links) {
            if (rules != null && (!managedNovelVisible(link) || !link.attr("href").startsWith("/book/"))) continue
            val match = (if (rules == null) CHAPTER_HREF.find(link.attr("href"))
                else MANAGED_CHAPTER.matchEntire(link.attr("href"))) ?: continue
            if (match.groupValues[1] != bookId) continue
            val number = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..100_000 } ?: continue
            val label = link.selectFirst("span.truncate")?.text()?.trim()
                ?.ifBlank { null }
                ?: link.select("span").lastOrNull()?.text()?.trim()?.ifBlank { null }
                ?: "第 $number 章"
            chapters += ComicChapter(
                id = "$bookId/$number",
                title = label,
                order = number.toFloat()
            )
        }
        return chapters.distinctBy { it.id }.sortedBy { it.order }
    }

    fun chapterText(html: String, rules: ManagedNativeNovel? = null): String {
        val doc = Jsoup.parse(html)
        if (rules != null) requireManagedNovelOpenPage(doc)
        val article = (if (rules?.get("reader") != null) doc.managedNode(rules, "reader")
            else doc.selectFirst("article.reading-text") ?: doc.selectFirst("article"))
            ?: throw SourceException.ParseError(tr("书阁未返回正文，页面可能已变化"))
        val paragraphs = article.select("p").filter { rules == null || managedNovelVisible(it) }.map { element: Element ->
            val content = if (element.select("pre, code").isEmpty()) element.text() else element.html()
            SourceBodyNormalizer.normalizeBlock(content)
                .filter { it == '\n' || it == '\t' || it.code >= 32 }.trim()
        }.filter { it.isNotBlank() }
        if (paragraphs.isEmpty()) {
            throw SourceException.ParseError(tr("本章正文为空，可能已下架或需要登录"))
        }
        val text = paragraphs.joinToString("\n\n")
        if (listOf("请登录后阅读", "請登入後閱讀", "购买本章", "購買本章", "本章未完").any(text::contains) ||
            (rules != null && (com.example.source.hasMissingNovelContent(text) ||
                listOf("完成年龄验证", "完成年齡驗證", "age verification required", "access denied").any { text.contains(it, true) }))) {
            throw SourceException.ParseError(tr("该章节未完整公开，书源无法读取"))
        }
        return text
    }
}
