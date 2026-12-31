package com.example.source.js

import com.example.comments.ChapterCommentSummary
import com.example.comments.NovelCommentPage
import com.example.comments.commentPageNumber
import com.example.comments.unsupportedComments

import com.example.i18n.tr

import android.content.Context
import android.util.Log
import com.example.source.*
import com.example.source.network.DirectCronetTransport
import com.example.source.sync.ManagedBundleMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一个 Venera 兼容的 JS 漫画源。
 * 通过 JsSourceEngine 调用源脚本的 search.load / comic.loadInfo / comic.loadEp。
 */

/**
 * 把 JS 源桥层的原始错误翻译成用户能看懂、能行动的中文提示。
 * 此前聚合搜索把所有非超时错误一律显示成「无结果」，真实原因（被墙需代理/需登录/登录过期）完全不可见。
 */
private val refusalStatus = Regex("""(?i)(?:status(?:\s+code)?|HTTP)[:：=\s]*(401|403|429|451)\b""")
private val strictMethodNotAllowed = Regex("""(?i)(?:Error:\s*)?(?:Invalid status code:\s*405|HTTP\s+405(?:\s+Method Not Allowed)?)""")
private val signInRequired = Regex(
    """(?i)not logged in|login (?:expired|required)|invalid account data|请先(?:在(?:书)?源管理中?)?登录|需要登录|未登录|登录已过期|请重新登录|请确认登录状态"""
)
private val verificationBarrier = Regex(
    """(?i)captcha|cloudflare|verification required|浏览器验证|源站验证|站点验证|需要验证|验证或拦截|站点访问受限"""
)
private val accessBarrier = Regex(
    """(?i)cloudflare|captcha|forbidden|too many requests|verification required|验证或拦截|需要验证|需要年龄验证|站点验证|浏览器验证|源站验证|站点访问受限|当前区域禁止访问|需要购买|登录或购买|付费|需要会员"""
)

internal fun jsAccessDenied(raw: String): Boolean =
    refusalStatus.containsMatchIn(raw) || signInRequired.containsMatchIn(raw) || accessBarrier.containsMatchIn(raw)

private fun isJsMethodNotAllowed(raw: String): Boolean =
    strictMethodNotAllowed.matches(
        raw.trimStart().lineSequence().first().substringBefore(", body:").substringBefore(" body=").trimEnd(),
    )

private fun jsMethodNotAllowedMessage(isDiscoverFeed: Boolean = false): String = if (isDiscoverFeed)
    tr("源站接口不支持该请求（HTTP 405），请使用可用的其他发现栏目")
else tr("源站接口不支持该请求（HTTP 405）")

internal fun friendlyJsSourceError(raw: String): String {
    val text = raw.trim()
    if (isJsMethodNotAllowed(text)) return jsMethodNotAllowedMessage()
    when (refusalStatus.find(text)?.groupValues?.get(1)) {
        "401" -> return tr("登录已过期：请在书源管理中重新登录")
        "403" -> return "源站拒绝访问（HTTP 403），请在书源管理中确认站点验证或使用其他可用书源"
        "429" -> return "请求过于频繁（HTTP 429），请稍后重试"
        "451" -> return "源站限制了当前地区的访问（HTTP 451），请使用其他可用书源"
    }
    return when {
        text.isEmpty() -> tr("JS 执行失败")
        signInRequired.containsMatchIn(text) -> tr("该源需要登录：请在书源管理中登录")
        text.contains("Cloudflare", true) || text.contains("当前区域禁止访问") ->
            "源站暂时拦截请求，请在书源管理中确认站点验证或稍后重试"
        text.startsWith("源站返回") || text.startsWith("接口数据") || text.startsWith("源站接口") ->
            text.lineSequence().first().substringBefore(" body=").take(160)
        text.contains("cannot read", true) || text.contains("Cannot read properties", true) ->
            "源站页面缺少必要内容，页面可能已变更或作品已下架，请更新书源后重试"
        text.contains("unexpected token", true) || text.contains("JSON.parse", true) ->
            "源站返回的接口内容异常，请稍后重试或切换该源线路"
        text.contains("ERR_", ignoreCase = true) ||
            text.contains("timed out", ignoreCase = true) ||
            text.contains("timeout", ignoreCase = true) ||
            text.contains("请求超时") ||
            text.contains("Connection reset", ignoreCase = true) ||
            text.contains("SocketException", ignoreCase = true) ||
            text.contains("Unable to resolve host", ignoreCase = true) ->
            "网络连接失败：请检查该源站点或稍后重试"
        else -> text.lineSequence().first().substringBefore(" body=").take(120)
    }
}

internal fun jsSourceFailure(raw: String, sourceKey: String? = null): SourceException =
    jsSourceFailure(raw, sourceKey, isDiscoverFeed = false)

internal fun jsSourceFailure(raw: String, sourceKey: String?, isDiscoverFeed: Boolean): SourceException {
    if (isJsMethodNotAllowed(raw)) return SourceException.NetworkError(jsMethodNotAllowedMessage(isDiscoverFeed))
    val status = refusalStatus.find(raw)?.groupValues?.get(1)
    if (status == "401" || status == null && signInRequired.containsMatchIn(raw))
        return SourceException.LoginRequired
    val verification = status == "403" || status == null && verificationBarrier.containsMatchIn(raw)
    if (verification && sourceKey in setOf("mycomic", "bilimanga")) {
        val name = if (sourceKey == "mycomic") "MYCOMIC" else "嗶哩漫畫"
        val code = if (status == "403") "（HTTP 403）" else ""
        return SourceException.NetworkError("$name 需要源站验证$code，请在书源管理中点击该源的「验证」后重试")
    }
    if (status == "403" && sourceKey == "goda")
        return SourceException.NetworkError("GoDa 源站拒绝访问（HTTP 403），请稍后重试或选择其他漫画源")
    if (raw.contains("19漫画两个站点线路均不可用")) {
        if (raw.contains("无效页面") || raw.contains("JSON.parse") || raw.contains("SyntaxError"))
            return SourceException.ParseError("19漫画返回了无效页面，请更新书源后重试")
        return SourceException.NetworkError("19漫画网络连接失败，请稍后重试或切换书源")
    }
    if (raw.contains("扑飞接口暂时无法连接"))
        return SourceException.NetworkError("扑飞漫画网络连接失败，请稍后重试或切换书源")
    val message = friendlyJsSourceError(raw)
    return if (status != null || verification || message.startsWith("源站返回网页") || message.startsWith("源站返回验证") ||
        message.startsWith("源站返回空响应") || message.contains("网络连接失败") || message.contains("拦截请求"))
        SourceException.NetworkError(message) else SourceException.ParseError(message)
}

enum class JsSourceKind { COMIC, NOVEL, EBOOK }

class JsComicSource(
    private val context: Context,
    val sourceKey: String,
    override val name: String,
    val version: String,
    private val script: String,
    private val insecureTls: Boolean = false,
    private val loginRequired: Boolean = sourceKey in JsSourceRepo.LOGIN_KEYS,
    private val importedClassName: String? = null,
    private val importedAccount: Boolean = false,
    private val importedSearch: Boolean = true,
    private val apkOwnsAiManhuaSearch: Boolean = false,
    private val apkOwnsManagedProfile: Boolean = false,
    private val catalogDefaultsEligible: Boolean = false,
    private val explicitId: String? = null,
    val sourceKind: JsSourceKind = JsSourceKind.COMIC,
    val supportsWholeBookEpub: Boolean = false,
    val supportsChapterInlineArtwork: Boolean = false,
    internal val repoManaged: Boolean = false,
    internal val repoScriptDigest: String? = null,
    private val supportDownloadOverride: Boolean = true,
) : ComicSource, UpdatableNovelSource {

    private var runtimeCallOverride: (suspend (String) -> String?)? = null

    internal constructor(
        context: Context, sourceKind: JsSourceKind = JsSourceKind.COMIC, sourceKey: String = "comment_fixture",
        importedClassName: String? = null, runtimeCall: suspend (String) -> String?,
    ) : this(context, sourceKey, "Fixture", "1", "", importedClassName = importedClassName, sourceKind = sourceKind) {
        runtimeCallOverride = runtimeCall
    }

    private fun sourceFailure(raw: String, isDiscoverFeed: Boolean = false) =
        jsSourceFailure(raw, sourceKey, isDiscoverFeed)
    override val id: String get() = explicitId ?: "js_$sourceKey"
    override val supportsInlineArtwork: Boolean get() = supportsChapterInlineArtwork
    @Volatile private var hasNovelCommentHook: Boolean? = null
    @Volatile private var hasComicBookComments: Boolean? = null
    @Volatile private var hasComicChapterComments: Boolean? = null
    private val usesWnacgCommentFallback: Boolean
        get() = sourceKind == JsSourceKind.COMIC && !isUserImported && sourceKey == "wnacg" && hasComicBookComments == false
    private val isManagedManwaba: Boolean
        get() = sourceKind == JsSourceKind.COMIC && !isUserImported && sourceKey == "manwaba"
    private val usesManwabaBookFallback: Boolean get() = isManagedManwaba && hasComicBookComments == false
    private val usesManwabaChapterFallback: Boolean get() = isManagedManwaba && hasComicChapterComments == false
    override val supportsNovelComments: Boolean
        get() = usesWnacgCommentFallback || usesManwabaBookFallback || usesManwabaChapterFallback ||
            (sourceKind == JsSourceKind.NOVEL && hasNovelCommentHook == true) ||
            (sourceKind == JsSourceKind.COMIC && (hasComicBookComments == true || hasComicChapterComments == true))

    override suspend fun probeNovelComments(): Boolean = withContext(Dispatchers.IO) {
        val needsProbe = when (sourceKind) {
            JsSourceKind.NOVEL -> hasNovelCommentHook == null
            JsSourceKind.COMIC -> hasComicBookComments == null || hasComicChapterComments == null
            JsSourceKind.EBOOK -> false
        }
        try {
            if (needsProbe) {
                val runtimeCall = runtimeCallOverride
                if (runtimeCall == null) getEngine() else createMutex.withLock {
                    if (!engineInitialized) {
                        readEngineShape(runtimeCall)
                        engineInitialized = true
                    }
                }
            }
            supportsNovelComments
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
    val isUserImported: Boolean get() = importedClassName != null
    // A confirmed replacement or rollback can carry a different script at the same displayed version.
    internal val downloadPageCacheRevision: String? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (sourceKey == "copy_manga" && !isUserImported)
            com.example.download.downloadSha256(script.toByteArray(Charsets.UTF_8))
        else null
    }
    val supportsImportedLogin: Boolean get() = isUserImported && importedAccount
    override val supportsDiscoverMetadata: Boolean get() = sourceKey != "hitomi"
    override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        try {
            val call = "typeof src.discoverMetadata === 'function' ? src.discoverMetadata(${q(bookId)}) : (src.comic?.loadInfo || src.novel?.loadInfo)?.call(src, ${q(bookId)})"
            val detailCall = if (sourceKey == "mxs" && !isUserImported && !repoManaged) {
                ManagedMxsCanonicalDetail.bind(syncMxsDetailRules(), call, script, "src.comic.loadInfo.call(src, ${q(bookId)})")
            } else call
            val result = callJsWithRetry(detailCall)
            if (result?.optBoolean("ok") != true) SourceResult.Error(sourceFailure(result?.optString("error") ?: tr("轻量元数据暂时不可用")))
            else SourceResult.Success(detailBook(result.optJSONObject("data") ?: JSONObject(), bookId, result.optBoolean("_cialloProtectMedia")))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { SourceResult.Error(SourceException.Unknown(tr("轻量元数据加载失败"), e)) }
    }

    private val discoverBridge by lazy { context.assets.open("venera/discover_bridge.js").bufferedReader().use { it.readText() } }
    private suspend fun discoverCall(request: JSONObject): JSONObject? {
        if (sourceKey == "manhuaren" && !isUserImported) {
            val enabled = com.example.source.sync.ManagedSourceCatalogRegistry.currentNativeComic(id)
                ?.manhuarenCountPagination == true
            return callJsWithRetry(
                "(() => { $discoverBridge; src." + ManagedManhuarenCategoryPagination.PROPERTY +
                    " = $enabled; return __cialloDiscover(src, $request); })()"
            )
        }
        if (sourceKey != "mxs" || isUserImported) {
            return callJsWithRetry("(() => { $discoverBridge; return __cialloDiscover(src, $request); })()",
                allowVomicGuestRules = sourceKey == "vomic" && !request.optBoolean("catalogOnly"))
        }
        val heading = com.example.source.sync.ManagedSourceCatalogRegistry.currentNativeComic(id)
            ?.mxsNewRankingHeading?.let(::q) ?: "null"
        // Reset per call, including when the catalog rolls the optional field back.
        return callJsWithRetry(
            "(() => { $discoverBridge; src." + ManagedMxsRankHeading.PROPERTY +
                " = $heading; return __cialloDiscover(src, $request); })()"
        )
    }

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<com.example.discover.DiscoverCatalog> =
        withContext(Dispatchers.IO) {
            try {
                val canResolve = resolveDynamic && !needsSignIn()
                val result = discoverCall(JSONObject().put("catalogOnly", true).put("resolveDynamic", canResolve))
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("书源目录无响应")))
                if (!result.optBoolean("ok")) return@withContext SourceResult.Error(
                    sourceFailure(result.optString("error"), isDiscoverFeed = true),
                )
                SourceResult.Success(JsDiscoverAdapter.catalog(result.optJSONObject("data") ?: JSONObject()))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { SourceResult.Error(SourceException.Unknown("书源目录加载失败：${e.message}", e)) }
        }

    override suspend fun discover(query: com.example.discover.DiscoverQuery): SourceResult<com.example.discover.DiscoverPage> =
        withContext(Dispatchers.IO) {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            try {
                val request = JSONObject().put("dimension", query.dimension.name.lowercase()).put("range", query.range)
                    .put("page", query.page).put("cursor", query.cursor).put("offset", query.offset)
                    .put("feedId", query.feedId).put("categoryId", query.categoryId).put("includeAdult", query.includeAdult)
                    .put("categoryIds", org.json.JSONArray(query.categoryIds)).put("status", query.status)
                val result = discoverCall(request) ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("书源无响应")))
                if (!result.optBoolean("ok")) return@withContext SourceResult.Error(
                    sourceFailure(result.optString("error"), isDiscoverFeed = true),
                )
                val data = result.optJSONObject("data") ?: JSONObject()
                payloadRules()?.let { rules ->
                    val key = rules["discoverRows"]
                    if (data.has(key)) data.put("entries", JsSourcePayload.requiredArray(data, key))
                    data.put("hasMore", data.optBoolean(rules["discoverMore"]))
                }
                val page = JsDiscoverAdapter.page(data, id, query)
                val protectedPage = if (!result.optBoolean("_cialloProtectMedia")) page else page.copy(
                    entries = page.entries.map { entry ->
                        entry.copy(book = entry.book.copy(cover = coverUrl(entry.book.cover.orEmpty(), true)))
                    },
                )
                val resolvedBooks = preResolveSearchCovers(protectedPage.entries.map { it.book })
                val finalPage = if (resolvedBooks.size == protectedPage.entries.size) {
                    protectedPage.copy(
                        entries = protectedPage.entries.mapIndexed { index, entry ->
                            val resolvedBook = resolvedBooks[index]
                            if (resolvedBook.cover != entry.book.cover) entry.copy(book = resolvedBook) else entry
                        },
                    )
                } else protectedPage
                SourceResult.Success(finalPage)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { SourceResult.Error(SourceException.Unknown("发现加载失败：${e.message}", e)) }
        }

    private val shareLinks by lazy {
        context.getSharedPreferences("work_detail_share_links", Context.MODE_PRIVATE)
    }
    private fun shareLinkKey(bookId: String) = org.json.JSONArray(listOf(id, bookId)).toString()
    private suspend fun rememberShareUrl(bookId: String, data: JSONObject) {
        val raw = data.optString("url")
        val url = DetailLink.valid(raw) ?: if (raw.isNotBlank()) {
            val base = callJs("src.baseUrl || null")?.optString("data").orEmpty()
            DetailLink.resolve(raw, base)
        } else null
        url?.let {
            shareLinks.edit().putString(shareLinkKey(bookId), it).apply()
        }
    }
    override suspend fun getShareUrl(bookId: String): String? {
        DetailLink.valid(bookId)?.let { return it }
        // Upstream uses path_word as the book ID; its public site uses /comic/{path_word}.
        // The API host is deliberately not used as a website address.
        if (sourceKey == "copy_manga" && bookId.matches(Regex("[A-Za-z0-9_-]{1,256}"))) {
            return "https://www.copy20.com/comic/$bookId"
        }
        DetailLink.valid(shareLinks.getString(shareLinkKey(bookId), null))?.let { return it }
        // These upstream API sources do not supply public ComicDetails.url.
        // Use the app detail link rather than making a redundant logged-in request.
        if (sourceKey in setOf("jm", "picacg")) return null
        // Fetch metadata only. Whole-gallery chapter loading may fetch every page just to count them.
        withContext(Dispatchers.IO) {
            chapterLoadMutex.withLock {
                DetailLink.valid(shareLinks.getString(shareLinkKey(bookId), null))?.let { return@withLock }
                val result = callJs("src.comic.loadInfo.call(src, ${q(bookId)})")
                if (result?.optBoolean("ok") == true) result.optJSONObject("data")?.let { rememberShareUrl(bookId, it) }
            }
        }
        return DetailLink.valid(shareLinks.getString(shareLinkKey(bookId), null))
    }

    override suspend fun getRegistrationUrl(): String? {
        // Literal links (e.g. Picacg) need no JS bootstrap or network request.
        val literal = Regex("""registerWebsite\s*:\s*(["'])([^"'\r\n]+)\1""")
            .find(script)?.groupValues?.get(2)
        validRegistrationUrl(literal)?.let { return it }
        return try {
            val json = getEngine().call("src.account && src.account.registerWebsite || null")
                ?.let(::JSONObject)
            validRegistrationUrl(json?.optString("data"))
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { null }
    }
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = importedSearch,
        supportDownload = supportDownloadOverride,
        supportComic = sourceKind == JsSourceKind.COMIC,
        supportOnlineText = sourceKind == JsSourceKind.NOVEL,
        supportEbook = sourceKind == JsSourceKind.EBOOK,
        searchRequiresLogin = loginRequired && !MyComicBrowserReader.sessionIsBrowserOnly(sourceKey) && sourceKey !in setOf("ikmmh", "vomic"),
        downloadRequiresLogin = loginRequired && !MyComicBrowserReader.sessionIsBrowserOnly(sourceKey) && sourceKey != "ikmmh"
    )

    private suspend fun needsSignIn() = capabilities.searchRequiresLogin && !isLoggedIn()

    private val createMutex = Mutex()
    private var engine: JsSourceEngine? = null
    private val verificationPrefs by lazy {
        context.getSharedPreferences("js_source_website_verification", Context.MODE_PRIVATE)
    }

    private suspend fun applyVerifiedUserAgent(runtime: JsSourceEngine, userAgent: String) {
        if (sourceKey !in setOf("mycomic", "bilimanga") || userAgent.isBlank()) return
        if (sourceKey == "bilimanga") {
            runtime.call("src.headers['User-Agent'] = ${q(userAgent)}")
            return
        }
        runtime.call("""
            (()=>{
                if (typeof headers !== 'undefined') {
                    headers['User-Agent'] = ${q(userAgent)};
                    for (const key of Object.keys(headers)) {
                        if (key.toLowerCase().startsWith('sec-ch-ua')) delete headers[key];
                    }
                }
            })()
        """.trimIndent())
    }
    private data class CachedChapters(val savedAt: Long, val chapters: List<ComicChapter>)
    private val chapterLoadMutex = Mutex()
    private val chapterCacheMonitor = Any()
    private val chapterCache = LinkedHashMap<String, CachedChapters>()
    private val detailCache = LinkedHashMap<String, Pair<Long, SearchBook>>()
    private val subIdCache = object : LinkedHashMap<String, String?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?): Boolean = size > 32
    }
    private val coverRequestCache = LinkedHashMap<String, CoverRequest>(64, 0.75f, true)
    private var chapterCacheEpoch = 0L
    private fun invalidateChapterCache() {
        synchronized(chapterCacheMonitor) {
            chapterCacheEpoch++
            chapterCache.clear()
            detailCache.clear()
            subIdCache.clear()
            coverRequestCache.clear()
            // Image configuration may contain the old account's authorization headers.
            imageConfigCache.clear()
        }
    }

    private fun cacheCoverRequest(rawUrl: String, request: CoverRequest) {
        synchronized(chapterCacheMonitor) {
            coverRequestCache[rawUrl] = request
            if (request.url != rawUrl) coverRequestCache[request.url] = request
            while (coverRequestCache.size > 512) {
                coverRequestCache.remove(coverRequestCache.keys.first())
            }
        }
    }

    private fun parseCoverConfig(rawUrl: String, data: JSONObject?, fallbackReferer: String?): CoverRequest {
        val normalizedRaw = normalizeCoverUrl(rawUrl)
        val merged = LinkedHashMap<String, String>()
        data?.optJSONObject("headers")?.let { hdr ->
            hdr.keys().forEach { k ->
                if (!hdr.isNull(k) && !DirectCronetTransport.isHopByHopOrRestrictedHeader(k)) {
                    merged[k] = hdr.optString(k)
                }
            }
        }
        data?.optString("referer")?.trim()?.ifBlank { null }?.let {
            if (merged.keys.none { k -> k.equals("Referer", true) }) merged["Referer"] = it
        }
        if (fallbackReferer != null && merged.keys.none { k -> k.equals("Referer", true) }) {
            merged["Referer"] = fallbackReferer
        }
        val rewrittenRaw = data?.optString("url")?.trim()?.ifBlank { null }
        val finalUrl = rewrittenRaw?.let(::normalizeCoverUrl)?.takeIf { candidate ->
            candidate.startsWith("https://", true) || candidate.startsWith("http://", true)
        }?.let { candidate ->
            if (isUserImported) ImportedComicSources.mediaUrl(candidate) ?: normalizedRaw else candidate
        } ?: normalizedRaw
        return CoverRequest(finalUrl, mediaHeaders(finalUrl, merged))
    }

    internal suspend fun preResolveCovers(books: List<SearchBook>): List<SearchBook> =
        preResolveSearchCovers(books)

    private suspend fun preResolveSearchCovers(books: List<SearchBook>): List<SearchBook> {
        if (books.isEmpty()) return books
        val urls = books.mapNotNull { book ->
            book.cover?.takeIf { it.isNotBlank() && !ManagedBundleMedia.token(it) }
        }.distinct()
        if (urls.isEmpty()) return books
        if (hasThumbnailHook == false) {
            val base = cachedBaseUrl.orEmpty()
            val fallbackReferer = if (base.startsWith("https://", true)) {
                if (base.endsWith("/")) base else "$base/"
            } else null
            for (raw in urls) {
                cacheCoverRequest(raw, parseCoverConfig(raw, null, fallbackReferer))
            }
            return books
        }
        val resolvedByRaw = LinkedHashMap<String, CoverRequest>()
        runCatching {
            val urlsJson = JSONArray(urls).toString()
            val obj = callJs(
                """(() => {
                    const urls = $urlsJson;
                    const fn = src.comic && typeof src.comic.onThumbnailLoad === 'function' ? src.comic.onThumbnailLoad : null;
                    const base = typeof src.baseUrl === 'string' ? src.baseUrl.trim() : '';
                    const items = {};
                    for (const u of urls) {
                        if (!fn) continue;
                        try {
                            const cfg = fn.call(src, u);
                            if (cfg && typeof cfg === 'object' && typeof cfg.then !== 'function') {
                                items[u] = cfg;
                            }
                        } catch (_) {}
                    }
                    return { items, baseUrl: base, hasThumb: !!fn };
                })()""".trimIndent()
            )
            if (obj?.optBoolean("ok") == true) {
                val data = obj.optJSONObject("data")
                val items = data?.optJSONObject("items")
                val hasThumb = data?.optBoolean("hasThumb") == true
                val baseUrl = data?.optString("baseUrl")?.trim().orEmpty()
                hasThumbnailHook = hasThumb
                if (baseUrl.isNotBlank()) cachedBaseUrl = baseUrl
                val fallbackReferer = if (!hasThumb && baseUrl.startsWith("https://", true)) {
                    if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
                } else null
                for (raw in urls) {
                    val cfg = items?.optJSONObject(raw)
                    if (cfg != null || !hasThumb) {
                        val req = parseCoverConfig(raw, cfg, fallbackReferer)
                        resolvedByRaw[raw] = req
                        cacheCoverRequest(raw, req)
                    }
                }
            }
        }
        if (resolvedByRaw.isEmpty()) return books
        return books.map { book ->
            val raw = book.cover
            val resolved = if (raw != null) resolvedByRaw[raw] else null
            if (resolved != null && resolved.url != raw) book.copy(cover = resolved.url) else book
        }
    }

    private val imageConfigCache = JsChapterImageCache()
    @Volatile private var hasImageHook: Boolean? = null
    @Volatile private var hasThumbnailHook: Boolean? = null
    @Volatile private var cachedBaseUrl: String? = null

    private var engineInitialized = false

    private suspend fun getEngine(): JsSourceEngine {
        return createMutex.withLock {
            val runtime = engine ?: JsSourceEngine(
                runtimeJs = VeneraRuntime.get(context),
                sourceJs = script,
                sourceKey = sourceKey,
                context = context,
                insecureTls = insecureTls,
                importedClassName = importedClassName,
                catalogDefaultsEligible = catalogDefaultsEligible,
            ).also { engine = it }
            if (!engineInitialized) {
                readEngineShape(runtime::call)
                // MYCOMIC HTML and image hooks share the actual browser identity.
                // Persist it only after verification; an unverified UA is not a login flag.
                val browserAgent = if (sourceKey == "mycomic") {
                    verificationPrefs.getString("${sourceKey}_user_agent", null)
                        ?: android.webkit.WebSettings.getDefaultUserAgent(context)
                } else if (sourceKey == "bilimanga") verificationPrefs.getString("${sourceKey}_user_agent", null) else null
                browserAgent?.let { userAgent ->
                    applyVerifiedUserAgent(runtime, userAgent)
                }
                engineInitialized = true
            }
            runtime
        }
    }

    private suspend fun readEngineShape(call: suspend (String) -> String?) {
        val shape = call(
            """(() => ({
                hasImage: typeof src.comic?.onImageLoad === 'function',
                hasThumb: typeof src.comic?.onThumbnailLoad === 'function',
                hasNovelComments: ${if (sourceKind == JsSourceKind.NOVEL) JsNovelCommentBridge.probe else "false"},
                hasComicBookComments: ${if (sourceKind == JsSourceKind.COMIC) JsComicCommentBridge.probeBook else "false"},
                hasComicChapterComments: ${if (sourceKind == JsSourceKind.COMIC) JsComicCommentBridge.probeChapter else "false"},
                baseUrl: typeof src.baseUrl === 'string' ? src.baseUrl.trim() : ''
            }))()""".trimIndent()
        )?.let(::JSONObject)
        val data = shape?.takeIf { it.optBoolean("ok") }?.optJSONObject("data") ?: return
        hasImageHook = data.optBoolean("hasImage")
        hasThumbnailHook = data.optBoolean("hasThumb")
        hasNovelCommentHook = data.optBoolean("hasNovelComments")
        hasComicBookComments = data.optBoolean("hasComicBookComments")
        hasComicChapterComments = data.optBoolean("hasComicChapterComments")
        cachedBaseUrl = data.optString("baseUrl").trim().ifBlank { null }
    }

    private fun payloadRules() = if (isUserImported || repoManaged) null else
        com.example.source.sync.ManagedSourceCatalogRegistry.current()?.comicPayload(id)
    private var payloadSnapshot: com.example.source.sync.ComicPayloadRules? = null
    private var managedComicSnapshot: Map<String, String> = emptyMap()
    private var lastMxsDetailRules = ManagedMxsCanonicalDetail.Selection()

    private fun syncMxsDetailRules(): ManagedMxsCanonicalDetail.Selection {
        if (sourceKey != "mxs" || isUserImported || repoManaged) return ManagedMxsCanonicalDetail.Selection()
        val next = ManagedMxsCanonicalDetail.active(id)
        synchronized(chapterCacheMonitor) {
            if (next != lastMxsDetailRules) {
                lastMxsDetailRules = next
                invalidateChapterCache()
            }
        }
        return next
    }

    private fun managedComicInvocation(): com.example.source.sync.BundledComicRuleSnapshot {
        syncMxsDetailRules()
        synchronized(chapterCacheMonitor) {
            val current = payloadRules()
            if (current !== payloadSnapshot) {
                payloadSnapshot = current
                invalidateChapterCache()
            }
        }
        if (!apkOwnsManagedProfile || isUserImported || repoManaged)
            return com.example.source.sync.BundledComicRuleSnapshot(emptyMap(), false)
        val invocation = com.example.source.sync.ManagedSourceCatalogRegistry.bundledComicRuleSnapshot(id)
        val fields = invocation.fields
        synchronized(chapterCacheMonitor) {
            if (managedComicSnapshot != fields) {
                managedComicSnapshot = fields
                invalidateChapterCache()
            }
        }
        return invocation
    }

    private fun managedComicFields(): Map<String, String> = managedComicInvocation().fields

    private suspend fun callJs(jsCall: String, allowVomicGuestRules: Boolean = false): JSONObject? {
        val invocation = managedComicInvocation()
        val epoch = synchronized(chapterCacheMonitor) { chapterCacheEpoch }
        fun payload(fields: Map<String, String>): String = if (apkOwnsManagedProfile && !isUserImported) {
            // The downloaded data is a quoted JSON string, never part of a script expression.
            // One runtime operation sees one rule snapshot. Reset only derived catalogue caches.
            val json = q(JSONObject(fields).toString())
            """(async () => {
                const key = $json;
                if (src.__cialloRuleKey !== key) {
                    src.__cialloRuleKey = key;
                    src.__cialloRules = Object.freeze(JSON.parse(key));
                    if (src.catalogs) src.catalogs = {};
                    if (src.browseCategories) src.browseCategories = null;
                    if (src.browseFilters) src.browseFilters = {};
                    src.__cialloDynamicCategories = null;
                }
                return await ($jsCall);
            })()""".trimIndent()
        } else jsCall
        val runtimeCall = runtimeCallOverride
        val (raw, applied) = if (runtimeCall != null) runtimeCall(payload(invocation.fields)) to true else {
            val runtime = getEngine()
            when {
                !invocation.vomicGuestOnly -> runtime.call(payload(invocation.fields)) to true
                allowVomicGuestRules -> runtime.callVomicGuestMetadata(payload(emptyMap()), payload(invocation.fields))
                else -> runtime.call(payload(emptyMap())) to false
            }
        }
        if (raw == null) return null
        return try {
            JSONObject(raw).also { result ->
                // Flags are set from this exact invocation's rule snapshot, not the next revision.
                result.put("_cialloProtectMedia", applied && invocation.protectCover)
                result.put("_cialloProtectPages", applied && invocation.fields.keys.any {
                    it in setOf("readerRowClass", "readerImageClass", "readerImagesKey", "pagesPayloadKey")
                })
                if (capabilities.downloadRequiresLogin && !result.optBoolean("ok") &&
                    sourceFailure(result.optString("error")) === SourceException.LoginRequired
                ) {
                    synchronized(chapterCacheMonitor) {
                        if (epoch == chapterCacheEpoch) {
                            engine?.setLoggedIn(false)
                            invalidateChapterCache()
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** 网络类错误（超时/断连/重置）自动重试一次，源站抽风时大幅提高成功率。 */
    private suspend fun callJsWithRetry(jsCall: String, allowVomicGuestRules: Boolean = false): JSONObject? {
        var result = callJs(jsCall, allowVomicGuestRules)
        // These adapters already handle complete GET retries, multiple origins or manual verification.
        if (sourceKey in setOf("pufei", "bilimanga", "nineteen", "aimanhua", "mycomic")) return result
        val err = result?.optString("error", "") ?: ""
        if (jsAccessDenied(err) || sourceKey == "copy_manga" && ManagedCopyMangaSearchRows.isLayoutMismatch(err)) return result
        val retryable = (sourceKey in setOf("copy_manga", "copy_manga_multi_accounts") && result?.optBoolean("ok") == false) ||
            err.contains("timeout", ignoreCase = true) ||
            err.contains("timed out", ignoreCase = true) ||
            err.contains("ERR_CONNECTION", ignoreCase = true) ||
            err.contains("ERR_EMPTY_RESPONSE", ignoreCase = true) ||
            err.contains("ERR_RESPONSE_HEADERS_TRUNCATED", ignoreCase = true) ||
            err.contains("Connection reset", ignoreCase = true) ||
            err.contains("SocketException", ignoreCase = true) ||
            err.contains("connect", ignoreCase = true)
        if (retryable) {
            kotlinx.coroutines.delay(900)
            if (sourceKey in setOf("copy_manga", "copy_manga_multi_accounts")) {
                runCatching { callJs("src.refreshAppApi ? src.refreshAppApi() : null") }
            }
            result = callJs(jsCall, allowVomicGuestRules)
        }
        return result
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> =
        withContext(Dispatchers.IO) {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            if (!capabilities.supportSearch) return@withContext SourceResult.Error(SourceException.ParseError(tr("该源未提供搜索接口")))
            try {
                val wnacgLayout = if (sourceKey == "wnacg" && !isUserImported) {
                    com.example.source.sync.ManagedSourceCatalogRegistry.currentNativeComic(id)?.wnacgSearchResultLayout
                } else null
                val expression = if (wnacgLayout != null) {
                    "CialloSourceResponse.search(src, ${q(keyword)}, null, ${q(wnacgLayout)})"
                } else if (sourceKey == "aimanhua" && !isUserImported) {
                    // Do not share signed rule data with imported/remote scripts with the same key.
                    val officialClass = if (apkOwnsAiManhuaSearch) {
                        com.example.source.sync.ManagedSourceCatalogRegistry.currentAiManhuaSearch()?.resultClass
                    } else null
                    if (officialClass == null) "src.loadSearchPages(${q(keyword)})"
                    else "src.loadSearchPages(${q(keyword)}, ${q(officialClass)})"
                } else if (sourceKey == "copy_manga" && !isUserImported) {
                    val field = com.example.source.sync.ManagedSourceCatalogRegistry.currentNativeComic(id)
                        ?.copyMangaSearchRowsKey ?: ManagedCopyMangaSearchRows.DEFAULT
                    if (field != ManagedCopyMangaSearchRows.DEFAULT && !ManagedCopyMangaSearchRows.supportsOverride(script))
                        return@withContext SourceResult.Error(SourceException.ParseError(tr("当前拷贝漫画书源不支持该搜索规则")))
                    "(() => { src." + ManagedCopyMangaSearchRows.PROPERTY +
                        " = ${q(field)}; return CialloSourceResponse.search(src, ${q(keyword)}); })()"
                } else {
                    val preset = if (catalogDefaultsEligible && !isUserImported && sourceKey == "mycomic")
                        com.example.source.sync.ManagedSourceCatalogRegistry.currentLegacyDefaults(id)?.searchSort else null
                    if (preset == null) "CialloSourceResponse.search(src, ${q(keyword)})"
                    else "CialloSourceResponse.search(src, ${q(keyword)}, ${q(preset)})"
                }
                var obj = (if (wnacgLayout == null)
                    callJsWithRetry(expression, allowVomicGuestRules = sourceKey == "vomic")
                else callJs(expression))
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                // Copied circle/artist labels contain parenthesized aliases. Hitomi's
                // whitespace AND search treats those parentheses as literal index terms.
                if (sourceKey == "hitomi" && obj.optBoolean("ok") &&
                    obj.optJSONObject("data")?.optJSONArray("comics")?.length() == 0) {
                    val circle = keyword.trim().replace(Regex("\\s*[（(][^()（）]+[）)]\\s*$"), "").trim()
                    if (circle.isNotBlank() && circle != keyword.trim()) {
                        obj = callJsWithRetry("CialloSourceResponse.search(src, ${q(circle)})") ?: obj
                    }
                }
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    if (jsAccessDenied(err)) return@withContext SourceResult.Error(sourceFailure(err))
                    if (wnacgLayout != null) {
                        if (ManagedWnacgSearchLayout.isLayoutError(err))
                            return@withContext SourceResult.Error(SourceException.ParseError(tr("配置的搜索结果区缺失或不唯一，请更新书源")))
                        return@withContext SourceResult.Error(sourceFailure(err))
                    }
                    if (sourceKey == "copy_manga" && ManagedCopyMangaSearchRows.isLayoutMismatch(err))
                        return@withContext SourceResult.Error(SourceException.ParseError(tr("拷贝漫画搜索结果格式已变化，请检查书源规则")))
                    // 号码牌直达：源搜索接口报错（部分源对纯数字 ID 无搜索结果甚至报错）时，按 ID 直接加载详情
                    numericIdFallback(keyword)?.let {
                        return@withContext SourceResult.Success(listOf(it))
                    }
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val mapping = payloadRules()
                val comics = JsSourcePayload.requiredArray(obj.optJSONObject("data"), mapping?.get("searchRows") ?: "comics")
                val books = (0 until comics.length()).mapNotNull { i ->
                    val c = comics.optJSONObject(i) ?: return@mapNotNull null
                    val id = JsSourcePayload.string(c, "id")
                    val title = JsSourcePayload.string(c, mapping?.get("searchTitle") ?: "title")
                    if (id.isBlank() || title.isBlank()) return@mapNotNull null
                    buildSearchBook(c, id, titleOverride = title, managed = obj.optBoolean("_cialloProtectMedia"))
                }
                // 号码牌直达：搜索结果为空且关键词是纯数字号牌时，按 ID 直接加载详情
                if (comics.length() > 0 && books.isEmpty()) throw SourceException.ParseError(tr("源站搜索条目缺少作品编号或标题，请更新书源后重试"))
                if (books.isEmpty() && wnacgLayout == null) {
                    numericIdFallback(keyword)?.let {
                        val resolved = preResolveSearchCovers(listOf(it))
                        return@withContext SourceResult.Success(resolved)
                    }
                }
                SourceResult.Success(preResolveSearchCovers(books))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                SourceResult.Error(e)
            } catch (e: Exception) {
                Log.e("JsComic[$sourceKey]", "search failed", e)
                SourceResult.Error(SourceException.Unknown("JS 搜索失败: ${e.message}", e))
            }
        }

    /**
     * 号码牌直达：部分漫画源的搜索接口对纯数字 ID 无结果（原 App 里这类输入会直接跳转到
     * 漫画页面），这里用 comic.loadInfo 按号牌直接加载详情并作为单条搜索结果返回，
     * 点开即进入漫画页。仅当关键词是数字号牌（可带 # 前缀，禁漫也接受 JM 前缀）时尝试一次；
     * 失败或源不支持则返回 null，维持原有搜索结果——正常关键词搜索永远不会走到这里。
     */
    private suspend fun numericIdFallback(keyword: String): SearchBook? {
        val numericId = keyword.trim().removePrefix("#").let {
            if (sourceKey == "jm" && it.startsWith("jm", true)) it.drop(2).trim() else it
        }
        if (!numericId.matches(Regex("\\d{1,15}"))) return null
        return try {
            val obj = callJs("src.comic.loadInfo.call(src, ${q(numericId)})") ?: return null
            if (!obj.optBoolean("ok")) return null
            val data = obj.optJSONObject("data") ?: return null
            val title = data.optString("title").trim()
            if (title.isBlank()) return null
            rememberShareUrl(numericId, data)
            val metadata = JsComicMetadata.book(data, id, numericId)
            metadata.copy(title = title, cover = coverUrl(metadata.cover.orEmpty(), obj.optBoolean("_cialloProtectMedia")), comicId = numericId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("JsComic[$sourceKey]", "号码牌直达尝试失败: ${e.message}")
            null
        }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> =
        withContext(Dispatchers.IO) {
            managedComicFields()
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            chapterLoadMutex.withLock {
                val mxsDetailRules = syncMxsDetailRules()
                val now = android.os.SystemClock.elapsedRealtime()
                val (cached, epoch) = synchronized(chapterCacheMonitor) {
                    chapterCache[bookId]?.takeIf { now - it.savedAt < 60_000 } to chapterCacheEpoch
                }
                if (cached != null) return@withLock SourceResult.Success(cached.chapters)
                val result = loadChapters(bookId, mxsDetailRules)
                syncMxsDetailRules()
                if (result is SourceResult.Success && result.data.isNotEmpty() && result.data.size <= 10_000) {
                    synchronized(chapterCacheMonitor) {
                        if (epoch == chapterCacheEpoch) {
                            chapterCache[bookId] = CachedChapters(android.os.SystemClock.elapsedRealtime(), result.data)
                            while (chapterCache.size > 8 || chapterCache.values.sumOf { it.chapters.size } > 10_000) {
                                chapterCache.remove(chapterCache.keys.first())
                            }
                        }
                    }
                }
                result
            }
        }

    private suspend fun loadChapters(bookId: String, mxsDetailRules: ManagedMxsCanonicalDetail.Selection): SourceResult<List<ComicChapter>> =
        withContext(Dispatchers.IO) {
            try {
                val detailEpoch = synchronized(chapterCacheMonitor) { chapterCacheEpoch }
                val call = "((src.comic?.loadInfo || src.novel?.loadInfo).call(src, ${q(bookId)}))"
                val detailCall = if (sourceKey == "mxs" && !isUserImported && !repoManaged) ManagedMxsCanonicalDetail.bind(mxsDetailRules, call, script) else call
                val obj = callJsWithRetry(detailCall)
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val data = obj.optJSONObject("data") ?: return@withContext SourceResult.Error(
                    SourceException.ParseError(tr("JS 源无数据"))
                )
                val mapping = payloadRules()
                mapping?.detail(data)
                if (JsSourcePayload.string(data, "title").isBlank()) throw SourceException.ParseError(tr("源站未返回有效作品详情，请更新书源或稍后重试"))
                val chapters = JsSourcePayload.chapters(data, mapping?.get("catalogRows") ?: "chapters")
                var hasExplicitOrder = true
                val list = (0 until chapters.length()).mapNotNull { i ->
                    val c = chapters.optJSONObject(i) ?: return@mapNotNull null
                    val epId = JsSourcePayload.string(c, "id")
                    val title = JsSourcePayload.string(c, mapping?.get("chapterTitle") ?: "title")
                    if (epId.isBlank() || title.isBlank()) return@mapNotNull null
                    hasExplicitOrder = hasExplicitOrder && c.has("order") && !c.isNull("order") &&
                        c.optDouble("order", Double.NaN).toFloat().isFinite()
                    ComicChapter(
                        id = "$bookId\u0001$epId",
                        title = title,
                        volume = JsSourcePayload.string(c, "group").ifBlank { null },
                        order = c.optDouble("order", 0.0).toFloat(),
                        external = c.optBoolean("external") || JsSourcePayload.string(c, "externalUrl").isNotBlank(),
                        externalUrl = JsSourcePayload.string(c, "externalUrl").let {
                            if (isUserImported) ImportedComicSources.mediaUrl(it) else DetailLink.valid(it)
                        }
                    )
                }
                // 与 Venera 一致：单图集/画廊类源（nhentai/hitomi/ehentai 等）
                // loadInfo 不返回 chapters，App 会合成一个“整本阅读”章节
                if (chapters.length() != list.size) throw SourceException.ParseError(tr("源站目录包含缺失或异常的章节，请更新书源或稍后重试"))
                rememberShareUrl(bookId, data)
                syncMxsDetailRules()
                val detail = detailBook(data, bookId, obj.optBoolean("_cialloProtectMedia"))
                synchronized(chapterCacheMonitor) {
                    if (detailEpoch == chapterCacheEpoch) {
                        if (sourceKind == JsSourceKind.COMIC) subIdCache[bookId] = comicSubId(data)
                        detailCache[bookId] = android.os.SystemClock.elapsedRealtime() to detail
                        while (detailCache.size > 8) detailCache.remove(detailCache.keys.first())
                    }
                }
                if (list.isEmpty() && sourceKind == JsSourceKind.NOVEL) {
                    SourceResult.Success(emptyList())
                } else if (list.isEmpty() && (mapping?.episodic ?: JsSourcePayload.requiresCatalogue(sourceKey))) {
                    SourceResult.Error(SourceException.ParseError(tr("源站当前未提供这部作品的在线章节")))
                } else if (list.isEmpty()) {
                    SourceResult.Success(
                        listOf(
                            ComicChapter(
                                id = "$bookId\u0001",
                                title = data.optString("title").ifBlank { "开始阅读" },
                                order = 1f
                            )
                        )
                    )
                } else {
                    SourceResult.Success(JsChapterOrder.normalize(list, sourceKey, hasExplicitOrder))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("JsComic[$sourceKey]", "chapters failed", e)
                SourceResult.Error(if (e is SourceException) e else SourceException.Unknown("JS 章节加载失败: ${e.message}", e))
            }
        }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        withContext(Dispatchers.IO) {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            val pair = splitChapterId(chapterId)
                ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("无效章节 ID")))
            try {
                val call = "src.comic.loadEp.call(src, ${q(pair.first)}, ${q(pair.second)})"
                val chapterCall = if (sourceKey == "mxs" && !isUserImported) {
                    val preferDataSrc = com.example.source.sync.ManagedSourceCatalogRegistry.currentNativeComic(id)
                        ?.mxsPreferReaderDataSrc == true
                    "(() => { src." + ManagedMxsReaderPreference.PROPERTY + " = $preferDataSrc; return $call; })()"
                } else call
                val obj = callJsWithRetry(chapterCall)
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val rawUrls = JsSourcePayload.pages(obj.optJSONObject("data"), isUserImported, payloadRules()?.get("images") ?: "images")
                if (obj.optBoolean("_cialloProtectPages") && rawUrls.isNotEmpty()) {
                    // Fixed APK domain allowlist, HTTPS and verified public DNS; do not run
                    // legacy image hooks or pass user cookies through this path.
                    val guarded = rawUrls.map { raw ->
                        ManagedBundleMedia.image(sourceKey, JsSourcePayload.pageUrl(raw, false))
                            ?: return@withContext SourceResult.Error(SourceException.ParseError("Invalid managed comic page"))
                    }
                    return@withContext SourceResult.Success(guarded)
                }

                if (rawUrls.isEmpty()) {
                    SourceResult.Error(SourceException.ParseError(tr("该章节没有可读取的图片")))
                } else if (sourceKey == "hitomi" || sourceKey == "ehentai" || hasImageHook == false) {
                    // Hitomi has constant headers; EH uses lazy page resolution. For sources
                    // with no hook, avoid a QuickJS round-trip and GC for every image.
                    SourceResult.Success(rawUrls.map(::chapterPageUrl))
                } else {
                    // 应用 onImageLoad 返回的重写 URL（部分源会替换图片域名/签名）
                    // 顺序解析：部分源（ehentai）需要把上一页的 nl 传给下一页才能取到真实图片 URL
                    val resolved = mutableListOf<String>()
                    var prevNl: String? = null
                    rawUrls.forEach { rawUrl ->
                        val config = resolveImageConfig(chapterId, rawUrl, prevNl, refresh = true)
                        resolved.add(config.finalUrl)
                        prevNl = config.nl
                    }
                    val pages = if (sourceKey == "mxs") stripLeadingMxsSpacers(resolved) { url ->
                        val headers = imageConfigCache.resolved(chapterId, url)?.headers.orEmpty()
                        val cacheKey = com.example.ui.comic.comicRemoteCacheKey(url, headers)
                        val request = coil.request.ImageRequest.Builder(context)
                            .data(url).memoryCacheKey(cacheKey).diskCacheKey(cacheKey)
                            .size(com.example.ui.comic.ComicPageLoader.DECODE_MAX_EDGE)
                            .scale(coil.size.Scale.FIT).precision(coil.size.Precision.INEXACT)
                            .allowHardware(false)
                            .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
                            .build()
                        val result = com.example.ui.comicImageLoader(context).execute(request)
                        (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    } else resolved
                    if (pages.isEmpty()) SourceResult.Error(SourceException.ParseError(tr("该章仅包含空白图片")))
                    else SourceResult.Success(pages)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("JsComic[$sourceKey]", "images failed", e)
                SourceResult.Error(if (e is SourceException) e else SourceException.Unknown("JS 图片加载失败: ${e.message}", e))
            }
        }

    override suspend fun getChapterImageHeaders(
        chapterId: String,
        urls: List<String>
    ): Map<String, Map<String, String>> {
        if (needsSignIn()) throw SourceException.LoginRequired
        if (urls.isNotEmpty() && urls.all(ManagedBundleMedia::token)) return emptyMap()
        val result = HashMap<String, Map<String, String>>()
        if (sourceKey == "hitomi") return urls.associateWith { mapOf("Referer" to "https://hitomi.la/") }
        if (sourceKey == "ehentai") {
            urls.forEach { url ->
                result[url] = mapOf("Referer" to "https://e-hentai.org/")
            }
            return result
        }
        if (sourceKey == "goda") {
            urls.forEach { url ->
                result[url] = mapOf("Referer" to "https://godamh.com/", "User-Agent" to
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/108.0.5359.128 Mobile Safari/537.36")
            }
            return result
        }
        if (sourceKey == "wnacg") {
            val pair = splitChapterId(chapterId)
            val galleryId = pair?.second?.ifBlank { pair.first }.orEmpty()
            val baseUrl = callJs("src.baseUrl")?.optString("data").orEmpty()
                .ifBlank { "https://www.wn001.cfd" }
            val referer = "$baseUrl/photos-gallery-aid-$galleryId.html"
            urls.forEach { url ->
                result[url] = mapOf("Referer" to referer, "User-Agent" to
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/108.0.5359.128 Mobile Safari/537.36")
            }
            return result
        }
        urls.forEach { url ->
            val extra = if (hasImageHook == false) emptyMap() else
                (imageConfigCache.resolved(chapterId, url) ?: resolveImageConfig(chapterId, url)).headers
            val headers = mediaHeaders(url, extra)
            if (headers.isNotEmpty()) result[url] = headers
        }
        return result
    }

    override suspend fun resolveChapterImage(url: String): String? = withContext(Dispatchers.IO) {
        if (sourceKey != "ehentai") return@withContext null
        resolveEhentaiImage(url, 0, null)
    }

    private suspend fun resolveEhentaiImage(url: String, attempt: Int, prevNl: String?): String? {
        val config = try {
            resolveImageConfig("$url\u0001", url, prevNl = prevNl, refresh = attempt > 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (attempt < 2) {
                imageConfigCache.remove("$url\u0001", url)
                delay(700L * (attempt + 1))
                return resolveEhentaiImage(url, attempt + 1, prevNl)
            }
            Log.w("JsComic[ehentai]", "resolveEhentaiImage failed: ${e.message}")
            return null
        }
        val realUrl = config.finalUrl
        if (realUrl == url) {
            // 图片页解析失败（代理抽风/超时），清掉缓存重试拿新链接
            if (attempt < 2) {
                imageConfigCache.remove("$url\u0001", url)
                delay(700L * (attempt + 1))
                return resolveEhentaiImage(url, attempt + 1, config.nl ?: prevNl)
            }
            return null
        }
        if (!isEhentaiHathImageUrl(realUrl)) return realUrl
        // H@H 图床对 OkHttp 握手不友好，改用 Cronet 下载并缓存到本地，阅读器直接加载本地文件
        val cacheDir = File(context.cacheDir, "ehimg").apply { mkdirs() }
        val cacheFile = File(cacheDir, "${realUrl.hashCode().toUInt().toString(16)}.img")
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            val headers = config.headers + mapOf("Referer" to "https://e-hentai.org/")
            val bytes = getEngine().fetchImageBytes(realUrl, headers)
            if (bytes != null && bytes.isNotEmpty()) {
                runCatching { cacheFile.writeBytes(bytes) }
            }
            if ((cacheFile.length() == 0L || !cacheFile.exists()) && attempt < 2) {
                // keystamp 可能过期/H@H 节点不可达，携带 nl 切换新节点再下载
                imageConfigCache.remove("$url\u0001", url)
                delay(800L * (attempt + 1))
                return resolveEhentaiImage(url, attempt + 1, config.nl ?: prevNl)
            }
        }
        return if (cacheFile.exists() && cacheFile.length() > 0L) {
            android.net.Uri.fromFile(cacheFile).toString()
        } else {
            realUrl
        }
    }

    override suspend fun getResolvedHeaders(url: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (sourceKey != "ehentai") return@withContext emptyMap()
            imageConfigCache.gallery(url)?.headers.orEmpty()
        }

    private fun chapterPageUrl(raw: String): String {
        if (!isUserImported && sourceKey == "ehentai") {
            return ehentaiHttpsPageAddress(raw)
                ?: throw SourceException.ParseError(tr("源站图片列表包含缺失或异常的页面，请稍后重试"))
        }
        val checked = JsSourcePayload.pageUrl(raw, isUserImported)
        if (isUserImported || sourceKey != "mycomic") return checked
        val target = checked.toHttpUrlOrNull()
        if (target == null || !target.isHttps || target.port != 443 ||
            target.username.isNotEmpty() || target.password.isNotEmpty() ||
            (target.host != "biccam.com" && !target.host.endsWith(".biccam.com")) ||
            !target.encodedPath.startsWith("/chapters/")) {
            throw SourceException.ParseError(tr("源站图片列表包含缺失或异常的页面，请稍后重试"))
        }
        return checked
    }

    private suspend fun resolveImageConfig(
        chapterId: String,
        url: String,
        prevNl: String? = null,
        refresh: Boolean = false
    ): JsChapterImageCache.Config {
        if (!refresh) imageConfigCache.original(chapterId, url)?.let { return it }
        val epoch = synchronized(chapterCacheMonitor) { chapterCacheEpoch }
        val pair = splitChapterId(chapterId)
        val data = if (pair == null || hasImageHook == false) null else {
            val nlArg = prevNl?.let { ", ${q(it)}" } ?: ""
            val obj = callJsWithRetry(
                "(src.comic.onImageLoad ? src.comic.onImageLoad.call(src, ${q(url)}, ${q(pair.first)}, ${q(pair.second)}$nlArg) : null)"
            )
            if (obj?.optBoolean("ok") != true)
                throw sourceFailure(obj?.optString("error") ?: tr("JS 源无响应"))
            obj.optJSONObject("data")
        }
        val headers = LinkedHashMap<String, String>()
        data?.optJSONObject("headers")?.let { raw ->
            raw.keys().forEach { key ->
                if (!raw.isNull(key)) headers[key] = raw.optString(key)
            }
        }
        fun field(name: String): String? = data?.let { JsSourcePayload.string(it, name).ifBlank { null } }
        field("referer")?.let { value ->
            if (headers.keys.none { it.equals("Referer", true) }) headers["Referer"] = value
        }
        val finalUrl = chapterPageUrl(field("url") ?: url)
        val config = JsChapterImageCache.Config(url, finalUrl, headers, field("modifyImage"), field("nl"))
        val imageScope = sourceKey.takeIf { isUserImported }
        val target = if (config.modifyCode != null) getEngine() else null
        synchronized(chapterCacheMonitor) {
            if (epoch != chapterCacheEpoch) throw SourceException.LoginRequired
            imageConfigCache.put(chapterId, config)
            if (target != null) JsImageProcessor.register(finalUrl, target, config.modifyCode, imageScope)
            else JsImageProcessor.unregister(finalUrl, imageScope)
        }
        return config
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> {
        managedComicFields()
        if (needsSignIn()) return SourceResult.Error(SourceException.LoginRequired)
        fun cached(): SearchBook? = synchronized(chapterCacheMonitor) {
            detailCache[bookId]?.takeIf { android.os.SystemClock.elapsedRealtime() - it.first < 60_000 }?.second
        }
        cached()?.let { return SourceResult.Success(it) }
        // loadInfo supplies both metadata and chapters; getChapters serializes/caches the shared request.
        val result = getChapters(bookId)
        cached()?.let { return SourceResult.Success(it) }
        return if (result is SourceResult.Error) result
        else SourceResult.Error(SourceException.ParseError(tr("源站未返回作品详情")))
    }

    override suspend fun getChapterText(chapterId: String): SourceResult<String> =
        when (val content = getChapterContent(chapterId)) {
            is SourceResult.Success -> SourceResult.Success(content.data.text)
            is SourceResult.Error -> content
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> {
        if (sourceKind != JsSourceKind.COMIC) {
            return novelCommentCall("loadCommentSummary", bookId, chapterId) { data ->
                JsNovelCommentBridge.summary(data, id, name, bookId, chapterId)
            }
        }
        if (!probeNovelComments()) return unsupportedComments()
        val chapter = if ((hasComicChapterComments == true || usesManwabaChapterFallback) && chapterId.isNotBlank()) {
            getChapterComments(bookId, chapterId, null)
        } else null
        val book = if (hasComicBookComments == true || usesWnacgCommentFallback || usesManwabaBookFallback) {
            getBookReviews(bookId, null)
        } else null
        val chapterPage = chapter?.getOrNull()
        val bookPage = book?.getOrNull()
        if (chapterPage == null && bookPage == null) {
            ((chapter as? SourceResult.Error) ?: (book as? SourceResult.Error))?.let { return it }
        }
        return SourceResult.Success(ChapterCommentSummary(
            id, name, bookId, chapterId,
            chapterCommentCount = chapterPage?.totalCount ?: chapterPage?.items?.size ?: 0,
            bookReviewCount = bookPage?.totalCount ?: bookPage?.items?.size ?: 0,
        ))
    }

    override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
        novelCommentCall("loadParagraphComments", bookId, chapterId, paragraphIndex, anchorId, cursor) {
            JsNovelCommentBridge.page(it, id)
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> {
        if (sourceKind != JsSourceKind.COMIC) {
            return novelCommentCall("loadChapterComments", bookId, chapterId, cursor) { JsNovelCommentBridge.page(it, id) }
        }
        if (!probeNovelComments() || (hasComicChapterComments != true && !usesManwabaChapterFallback) || chapterId.isBlank()) {
            return SourceResult.Success(NovelCommentPage(emptyList()))
        }
        val pair = splitChapterId(chapterId)
        if (pair != null && pair.first != bookId) return unsupportedComments("评论章节与书籍不匹配")
        val episode = pair?.second ?: chapterId
        if (usesManwabaChapterFallback) return manwabaCommentCall(bookId, episode, cursor)
        return commentCall {
            val page = commentPageNumber(cursor, name)
            executeCommentCall(JsComicCommentBridge.chapterInvocation(bookId, episode, page)) {
                JsComicCommentBridge.parsePage(it, id, page, allowReplies = false)
            }
        }
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> {
        if (sourceKind != JsSourceKind.COMIC) {
            return novelCommentCall("loadBookReviews", bookId, null, cursor) { JsNovelCommentBridge.page(it, id) }
        }
        if (!probeNovelComments()) return SourceResult.Success(NovelCommentPage(emptyList()))
        if (usesManwabaBookFallback) return manwabaCommentCall(bookId, null, cursor)
        if (usesWnacgCommentFallback) return commentCall {
            val page = commentPageNumber(cursor, name)
            executeCommentCall(JsComicCommentBridge.wnacgBookInvocation(bookId, page)) { data ->
                JsComicCommentBridge.parseWnacgHtml(data.getString("body"), data.getString("baseUrl"), id, page)
            }
        }
        if (hasComicBookComments != true) return SourceResult.Success(NovelCommentPage(emptyList()))
        return comicBookCommentCall(bookId, cursor) { data, page ->
            JsComicCommentBridge.parsePage(data, id, page, allowReplies = !isManagedManwaba)
        }
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = if (sourceKind == JsSourceKind.COMIC && !isManagedManwaba && probeNovelComments() && hasComicBookComments == true) {
        comicBookCommentCall(bookId, cursor, replyTo = commentId) { data, page ->
            JsComicCommentBridge.parseReplies(data, id, page)
        }
    } else unsupportedComments()

    private suspend fun manwabaCommentCall(bookId: String, chapterId: String?, cursor: String?) = commentCall {
        val page = commentPageNumber(cursor, name)
        executeCommentCall(JsComicCommentBridge.manwabaInvocation(bookId, chapterId, page)) {
            JsComicCommentBridge.parseManwabaJson(it.getString("body"), id, page)
        }
    }

    private suspend fun <T> comicBookCommentCall(
        bookId: String, cursor: String?, replyTo: String? = null, parse: (JSONObject, Int) -> T,
    ): SourceResult<T> = commentCall {
        val page = commentPageNumber(cursor, name)
        val subId = if ((sourceKey == "wnacg" && !isUserImported) || isManagedManwaba) null else ensureComicSubId(bookId)
        executeCommentCall(JsComicCommentBridge.bookInvocation(bookId, subId, page, replyTo)) { parse(it, page) }
    }

    private fun comicSubId(data: JSONObject): String? =
        data.optString("subId").takeIf { it.isNotBlank() && it != "null" }

    private suspend fun ensureComicSubId(bookId: String): String? = chapterLoadMutex.withLock {
        val epoch = synchronized(chapterCacheMonitor) {
            if (subIdCache.containsKey(bookId)) return@withLock subIdCache[bookId]
            chapterCacheEpoch
        }
        val result = callJs("src.comic.loadInfo.call(src, ${q(bookId)})")
        if (result?.optBoolean("ok") != true) {
            throw sourceFailure(result?.optString("error") ?: "JS 源无响应")
        }
        comicSubId(result.getJSONObject("data")).also {
            synchronized(chapterCacheMonitor) {
                if (epoch == chapterCacheEpoch) subIdCache[bookId] = it
            }
        }
    }

    private val commentCallMutex = Mutex()
    private var nextCommentCallAt = 0L
    private var commentRefusal: SourceException? = null

    private suspend fun <T> novelCommentCall(
        method: String, bookId: String, chapterId: String?, vararg args: Any?, parse: (JSONObject) -> T,
    ): SourceResult<T> {
        if (sourceKind != JsSourceKind.NOVEL || !probeNovelComments()) return unsupportedComments()
        val pair = chapterId?.let { splitChapterId(it) }
        if (pair != null && pair.first != bookId) return unsupportedComments("评论章节与书籍不匹配")
        return commentCall {
            val call = JsNovelCommentBridge.invocation(method, listOfNotNull(bookId, pair?.second ?: chapterId) + args)
            executeCommentCall(call, parse)
        }
    }

    private suspend fun <T> commentCall(block: suspend () -> SourceResult<T>): SourceResult<T> = withContext(Dispatchers.IO) {
        try {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            commentCallMutex.withLock {
                val waitMs = nextCommentCallAt - android.os.SystemClock.elapsedRealtime()
                if (waitMs > 0) commentRefusal?.let { return@withLock SourceResult.Error(it) }
                delay(waitMs.coerceAtLeast(0))
                commentRefusal = null
                block()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (_: Exception) {
            SourceResult.Error(sourceFailure("源站返回的评论数据异常，请稍后重试"))
        }
    }

    private suspend fun <T> executeCommentCall(call: String, parse: (JSONObject) -> T): SourceResult<T> {
        nextCommentCallAt = android.os.SystemClock.elapsedRealtime() + 400
        val result = callJs(call)
        if (result?.optBoolean("ok") == true) return SourceResult.Success(parse(result.getJSONObject("data")))
        val message = result?.optString("error") ?: "JS 评论接口无响应"
        val failure = sourceFailure(message)
        if (jsAccessDenied(message) || message.contains("空响应")) {
            commentRefusal = failure
            nextCommentCallAt = android.os.SystemClock.elapsedRealtime() + 60_000
        }
        return SourceResult.Error(failure)
    }

    override suspend fun getChapterContent(chapterId: String): SourceResult<NovelChapterContent> =
        withContext(Dispatchers.IO) {
            if (sourceKind != JsSourceKind.NOVEL) {
                return@withContext SourceResult.Error(SourceException.ParseError(tr("该书源不支持文字章节")))
            }
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            val pair = splitChapterId(chapterId)
                ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("无效章节 ID")))
            try {
                val call = """
                    (() => {
                        const b = ${q(pair.first)}, c = ${q(pair.second)};
                        const fn = src.novel?.loadChapter || src.comic?.loadChapter || src.comic?.loadEp;
                        if (typeof fn !== 'function') throw new Error('该小说源未实现 loadChapter');
                        return fn.call(src, b, c);
                    })()
                """.trimIndent()
                val obj = callJsWithRetry(call)
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val rawData = obj.opt("data")
                when (rawData) {
                    is String -> {
                        val cleaned = rawData.replace("\r\n", "\n").trim()
                        if (cleaned.isBlank()) {
                            SourceResult.Error(SourceException.ParseError(tr("章节正文为空")))
                        } else {
                            SourceResult.Success(NovelChapterContent(cleaned))
                        }
                    }
                    is JSONObject -> {
                        val blocksArray = rawData.optJSONArray("blocks")
                        val blocks = mutableListOf<NovelChapterBlock>()
                        if (blocksArray != null) {
                            for (i in 0 until blocksArray.length()) {
                                val item = blocksArray.optJSONObject(i) ?: continue
                                val blockText = item.optString("text").trim()
                                val imageUrl = item.optString("imageUrl").trim().ifBlank { null }
                                val isHeading = item.optBoolean("isHeading", false)
                                val headersObj = item.optJSONObject("headers")
                                val headers = if (headersObj != null) {
                                    headersObj.keys().asSequence().associateWith { k -> headersObj.optString(k) }
                                } else emptyMap()
                                if (blockText.isNotEmpty() || imageUrl != null) {
                                    blocks += NovelChapterBlock(
                                        text = blockText,
                                        imageUrl = imageUrl,
                                        isHeading = isHeading,
                                        headers = headers,
                                    )
                                }
                            }
                        }
                        val rawText = rawData.optString("text").replace("\r\n", "\n").trim()
                        val joinedText = if (rawText.isNotBlank()) rawText else blocks
                            .mapNotNull { b -> b.text.takeIf { it.isNotBlank() } }
                            .joinToString("\n\n")
                        if (joinedText.isBlank() && blocks.isEmpty()) {
                            SourceResult.Error(SourceException.ParseError(tr("章节正文为空")))
                        } else if (blocks.isNotEmpty()) {
                            SourceResult.Success(NovelChapterContent(joinedText, blocks))
                        } else {
                            SourceResult.Success(NovelChapterContent(joinedText))
                        }
                    }
                    else -> SourceResult.Error(SourceException.ParseError(tr("章节正文格式无效")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("JsComic[$sourceKey]", "chapter text failed", e)
                SourceResult.Error(if (e is SourceException) e else SourceException.Unknown("JS 小说章节加载失败: ${e.message}", e))
            }
        }

    override suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook> {
        synchronized(chapterCacheMonitor) {
            chapterCache.remove(bookId)
            detailCache.remove(bookId)
        }
        return getDetail(bookId)
    }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        getDownloadInfo(bookId, null)

    override suspend fun getDownloadInfo(bookId: String, preferredFormat: String?): SourceResult<DownloadInfo> =
        withContext(Dispatchers.IO) {
            if (sourceKind == JsSourceKind.COMIC) {
                return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 漫画源请通过章节下载")))
            }
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            try {
                val fmtExpr = preferredFormat?.let(::q) ?: "null"
                val dlObj = callJsWithRetry(
                    """
                    (() => {
                        const fn = src.novel?.loadDownload || src.comic?.loadDownload;
                        return typeof fn === 'function' ? fn.call(src, ${q(bookId)}, $fmtExpr) : null;
                    })()
                    """.trimIndent()
                )
                val dlData = dlObj?.takeIf { it.optBoolean("ok") }?.optJSONObject("data")
                val directUrl = dlData?.optString("url").orEmpty().trim()
                if (directUrl.isNotBlank()) {
                    val format = dlData!!.optString("format").ifBlank { preferredFormat ?: "epub" }
                    val fileName = dlData.optString("fileName").ifBlank { "${sanitizeJsFileName(bookId)}.$format" }
                    val size = if (dlData.has("size") && !dlData.isNull("size")) dlData.optLong("size") else null
                    val headersObj = dlData.optJSONObject("headers")
                    val headers = headersObj?.keys()?.asSequence()?.associateWith { k -> headersObj.optString(k) }.orEmpty()
                    val referer = dlData.optString("referer").ifBlank { null }
                    return@withContext SourceResult.Success(DownloadInfo(directUrl, fileName, format, size, headers, referer))
                }
                if (dlObj != null && !dlObj.optBoolean("ok")) {
                    return@withContext SourceResult.Error(sourceFailure(dlObj.optString("error", "获取下载链接失败")))
                }
                if (!supportsWholeBookEpub) {
                    return@withContext SourceResult.Error(SourceException.ParseError(tr("当前书源未提供整本下载")))
                }
                val title = when (val detail = getDetail(bookId)) {
                    is SourceResult.Success -> detail.data.title.ifBlank { bookId }
                    is SourceResult.Error -> return@withContext detail
                }
                val safeTitle = sanitizeJsFileName(title).ifBlank { sanitizeJsFileName(bookId) }.ifBlank { "book" }
                val virtualUrl = "https://ciallo.local/unified-epub/${android.net.Uri.encode(id)}/${android.net.Uri.encode(bookId)}#ciallo-unified-epub-v1"
                SourceResult.Success(
                    DownloadInfo(
                        url = virtualUrl,
                        fileName = "$safeTitle.epub",
                        format = "epub",
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SourceResult.Error(if (e is SourceException) e else SourceException.Unknown("获取下载信息失败: ${e.message}", e))
            }
        }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> =
        withContext(Dispatchers.IO) {
            try {
                if (MyComicBrowserReader.sessionIsBrowserOnly(sourceKey)) {
                    // Interactive verification never accepts pasted or exported session tokens.
                    val verification = verifyWebsite()
                    if (verification is SourceResult.Success && verification.data) getEngine().setLoggedIn(true)
                    return@withContext verification
                }
                val obj = callJs(
                    """src.account && typeof src.account.login === 'function' ? src.account.login.call(src, ${q(credential.username)}, ${q(credential.password)}) : Promise.resolve(false)"""
                )
                if (obj?.optBoolean("ok") == true && obj?.optString("data") == "ok") {
                    getEngine().setLoggedIn(true)
                    invalidateChapterCache()
                    SourceResult.Success(true)
                } else {
                    val raw = obj?.optString("error", "") ?: ""
                    // The script's error can contain the request or response body; do not log it.
                    val msg = when {
                        raw.isBlank() -> tr("登录失败：账号或密码错误")
                        raw.contains("Invalid email", ignoreCase = true) ||
                            raw.contains("invalid password", ignoreCase = true) -> tr("登录失败：账号或密码错误")
                        raw.contains("ERR_", ignoreCase = true) ||
                            raw.contains("timed out", ignoreCase = true) ||
                            raw.contains("timeout", ignoreCase = true) ||
                            raw.contains("请求超时") ->
                            "登录失败：网络无法连接该源（该源被墙，请开系统代理或 VPN）"
                        else -> "登录失败：${friendlyJsSourceError(raw)}"
                    }
                    SourceResult.Error(SourceException.Unknown(msg))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SourceResult.Error(SourceException.Unknown("登录失败: ${e.message}", e))
            }
        }

    suspend fun verifyWebsite(): SourceResult<Boolean> {
        val url = when (sourceKey) {
            "mycomic" -> "https://mycomic.com/cn/comics?sort=-id"
            "nhentai" -> "https://nhentai.net/"
            "bilimanga" -> "https://www.bilimanga.net/search/%E6%BC%AB%E7%95%AB_1.html"
            else -> return SourceResult.Error(SourceException.Unknown(tr("该源不支持此验证入口")))
        }
        return try {
            val runtime = getEngine()
            val userAgent = android.webkit.WebSettings.getDefaultUserAgent(context)
            val verified = awaitWebsiteVerification(url, userAgent)
            if (!verified) SourceResult.Error(SourceException.Unknown(tr("站点验证尚未完成")))
            else {
                if (sourceKey in setOf("mycomic", "bilimanga")) {
                    applyVerifiedUserAgent(runtime, userAgent)
                    verificationPrefs.edit().putString("${sourceKey}_user_agent", userAgent).apply()
                }
                invalidateChapterCache()
                SourceResult.Success(true)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { SourceResult.Error(SourceException.Unknown(e.message ?: "站点验证失败", e)) }
    }

    /**
     * 站内注册（vomic 等支持 account.register 的源）：
     * JS 侧驱动弹窗链（邮箱→验证码→昵称→密码→注册→自动登录），
     * 注册成功自动登录后返回 Success。
     */
    suspend fun register(): SourceResult<Boolean> {
        return try {
            val obj = callJs(
                "src.account && typeof src.account.register === 'function' ? src.account.register.call(src) : Promise.reject(new Error('该源不支持站内注册'))"
            )
            if (obj?.optBoolean("ok") == true && obj?.optString("data") == "ok") {
                getEngine().setLoggedIn(true)
                invalidateChapterCache()
                SourceResult.Success(true)
            } else {
                val raw = obj?.optString("error", "") ?: ""
                SourceResult.Error(SourceException.Unknown(raw.ifBlank { "注册失败" }))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("注册失败: ${e.message}", e))
        }
    }

    override suspend fun logout() {
        runCatching {
            callJs("src.account && typeof src.account.logout === 'function' ? src.account.logout.call(src) : null")
        }
        runCatching { getEngine().setLoggedIn(false) }
        invalidateChapterCache()
    }

    override suspend fun isLoggedIn(): Boolean = withContext(Dispatchers.IO) {
        // Login state is local metadata. Reading it during launch must not load
        // QuickJS/native libraries or execute a source's initialization script.
        runCatching {
            context.getSharedPreferences(if (isUserImported) "js_source_data_$sourceKey" else "js_source_data", Context.MODE_PRIVATE)
                .getBoolean("logged_$sourceKey", false)
        }.getOrDefault(false)
    }

    override fun peekCoverRequest(url: String): CoverRequest? {
        if (url.isBlank()) return null
        if (ManagedBundleMedia.token(url)) return CoverRequest(url)
        val normalized = normalizeCoverUrl(url)
        return synchronized(chapterCacheMonitor) {
            coverRequestCache[url] ?: coverRequestCache[normalized]
        }
    }

    override suspend fun resolveCoverRequest(url: String): CoverRequest =
        withContext(Dispatchers.IO) {
            if (url.isBlank() || ManagedBundleMedia.token(url)) return@withContext CoverRequest(url)
            peekCoverRequest(url)?.let { return@withContext it }
            val normalized = normalizeCoverUrl(url)
            if (hasThumbnailHook == false) {
                val base = cachedBaseUrl.orEmpty()
                val fallbackReferer = if (base.startsWith("https://", true)) {
                    if (base.endsWith("/")) base else "$base/"
                } else null
                return@withContext parseCoverConfig(normalized, null, fallbackReferer).also {
                    cacheCoverRequest(url, it)
                }
            }
            val resolved = try {
                val obj = callJs(
                    """(() => {
                        const fn = src.comic && typeof src.comic.onThumbnailLoad === 'function' ? src.comic.onThumbnailLoad : null;
                        const base = typeof src.baseUrl === 'string' ? src.baseUrl.trim() : '';
                        if (fn) {
                            return Promise.resolve(fn.call(src, ${q(normalized)})).then(cfg => ({ cfg, baseUrl: base, hasThumb: true }));
                        }
                        return { cfg: null, baseUrl: base, hasThumb: false };
                    })()""".trimIndent()
                )
                if (obj?.optBoolean("ok") == true) {
                    val data = obj.optJSONObject("data")
                    val hasThumb = data?.optBoolean("hasThumb") == true
                    val baseUrl = data?.optString("baseUrl")?.trim().orEmpty()
                    hasThumbnailHook = hasThumb
                    if (baseUrl.isNotBlank()) cachedBaseUrl = baseUrl
                    val fallbackReferer = if (!hasThumb && baseUrl.startsWith("https://", true)) {
                        if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
                    } else null
                    parseCoverConfig(normalized, data?.optJSONObject("cfg"), fallbackReferer)
                } else {
                    CoverRequest(normalized, mediaHeaders(normalized, emptyMap()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                CoverRequest(normalized, mediaHeaders(normalized, emptyMap()))
            }
            cacheCoverRequest(url, resolved)
            resolved
        }

    override suspend fun getCoverHeaders(url: String): Map<String, String> =
        resolveCoverRequest(url).headers

    private fun coverUrl(raw: String, managed: Boolean = false): String? = when {
        isUserImported -> ImportedComicSources.mediaUrl(raw)
        managed -> ManagedBundleMedia.image(sourceKey, raw)
        else -> normalizeCoverUrl(raw).ifBlank { null }
    }

    private fun buildSearchBook(
        data: JSONObject,
        bookId: String,
        titleOverride: String? = null,
        managed: Boolean = false,
    ): SearchBook {
        if (sourceKind == JsSourceKind.NOVEL) {
            val title = titleOverride?.takeIf { it.isNotBlank() } ?: data.optString("title").trim()
            val author = data.optStringOrJoin("author").ifBlank { extractAuthorFromTags(data.optJSONArray("tags")) }
            val desc = data.optString("description").ifBlank { null }
            val tagsList = mutableListOf<String>()
            data.optJSONArray("tags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotBlank() }?.let(tagsList::add)
                }
            }
            val chaptersArr = data.optJSONArray("chapters")
            val chapterCount = when {
                data.has("chapterCount") && !data.isNull("chapterCount") -> data.optInt("chapterCount").takeIf { it > 0 }
                chaptersArr != null && chaptersArr.length() > 0 -> chaptersArr.length()
                else -> null
            }
            val novelInfo = NovelInfo(
                synopsis = data.optString("synopsis").ifBlank { desc },
                originalTitle = data.optString("originalTitle").ifBlank { null },
                status = data.optString("status").ifBlank { null },
                category = data.optString("category").ifBlank { null },
                latestChapter = data.optString("latestChapter").ifBlank { null },
                updatedAt = data.optString("updatedAt").ifBlank { data.optString("updateTime").ifBlank { null } },
                chapterCount = chapterCount,
                volumeCount = data.optInt("volumeCount").takeIf { data.has("volumeCount") && it > 0 },
                wordCount = data.optString("wordCount").ifBlank { null },
                publisher = data.optString("publisher").ifBlank { null },
                tags = tagsList.distinct(),
                translation = data.optString("translation").ifBlank { null },
                notice = data.optString("notice").ifBlank { null },
            )
            return SearchBook(
                id = bookId,
                sourceId = id,
                title = title,
                author = author,
                cover = coverUrl(data.optString("cover"), managed),
                description = desc,
                format = data.optString("format").ifBlank { "epub" },
                language = data.optString("language").ifBlank { null },
                downloadUrl = data.optString("downloadUrl").ifBlank { null },
                novelInfo = novelInfo,
            )
        }
        return JsComicMetadata.book(data, id, bookId).let { base ->
            val finalTitle = titleOverride?.takeIf { it.isNotBlank() } ?: base.title
            base.copy(
                title = finalTitle,
                cover = if (isUserImported || managed || titleOverride != null) {
                    coverUrl(data.optString("cover").ifBlank { base.cover.orEmpty() }, managed)
                } else base.cover,
            )
        }
    }

    private fun sanitizeJsFileName(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_").trim().take(80)

    private suspend fun detailBook(data: JSONObject, bookId: String, managed: Boolean): SearchBook {
        val book = buildSearchBook(data, bookId, managed = managed)
        val cover = book.cover?.takeIf { it.isNotBlank() } ?: return book
        val resolved = resolveCoverRequest(cover)
        return if (resolved.url == cover) book else book.copy(cover = resolved.url)
    }

    private fun mediaHeaders(url: String, headers: Map<String, String>): Map<String, String> {
        if (!isUserImported && MyComicBrowserReader.sessionIsBrowserOnly(sourceKey))
            return headers.filterKeys { !it.equals("Cookie", true) }
        if (!isUserImported) return headers
        val explicit = headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
        val cookie = JsCookieJar.mergeHeaders(explicit, JsCookieJar.cookieHeader(context, url, sourceKey))
        return headers.filterKeys { !it.equals("Cookie", true) && !it.equals(ImportedComicSources.MEDIA_SCOPE_HEADER, true) } +
            mapOf("Cookie" to cookie, ImportedComicSources.MEDIA_SCOPE_HEADER to sourceKey)
    }

    private fun splitChapterId(chapterId: String): Pair<String, String>? {
        val sep = chapterId.indexOf('\u0001')
        if (sep <= 0) return null
        return chapterId.substring(0, sep) to chapterId.substring(sep + 1)
    }

    private fun q(value: String): String = org.json.JSONObject.quote(value)

    /** 兼容数组/对象形式的作者字段（jm 的 author 是数组，picacg 等为字符串）。 */
    private fun JSONObject.optStringOrJoin(key: String): String = when (val v = opt(key)) {
        is String -> v.trim()
        is JSONArray -> (0 until v.length()).mapNotNull { i ->
            v.optString(i).trim().ifBlank { null }
        }.distinct().joinToString("、")
        is JSONObject -> v.optString("name", "").trim()
        else -> ""
    }

    /** 从 tags 中提取 artist/author/cosplayer/group 作为作者兜底。 */
    private fun extractAuthorFromTags(tags: JSONArray?): String {
        if (tags == null) return ""
        val hits = mutableListOf<String>()
        for (i in 0 until tags.length()) {
            val t = tags.optString(i)
            val lower = t.lowercase()
            val hit = when {
                lower.startsWith("artist:") -> t.substringAfter(':').trim()
                lower.startsWith("author:") -> t.substringAfter(':').trim()
                lower.startsWith("cosplayer:") -> t.substringAfter(':').trim()
                lower.startsWith("group:") -> t.substringAfter(':').trim()
                else -> null
            }
            if (!hit.isNullOrBlank()) hits.add(hit)
        }
        return hits.distinct().joinToString("、")
    }

}

/** 缓存 Venera 运行时脚本，避免每个源重复读 assets。 */
internal object VeneraRuntime {
    @Volatile
    private var cached: String? = null

    fun get(context: Context): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val text = context.assets.open("venera/_venera_.js")
                .bufferedReader()
                .use { it.readText() }
            cached = text
            return text
        }
    }
}
