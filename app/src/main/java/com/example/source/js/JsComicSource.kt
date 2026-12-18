package com.example.source.js

import com.example.i18n.tr

import android.content.Context
import android.util.Log
import com.example.source.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

internal fun friendlyJsSourceError(raw: String): String {
    val text = raw.trim()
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

internal fun jsSourceFailure(raw: String, sourceKey: String? = null): SourceException {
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
) : ComicSource {

    private fun sourceFailure(raw: String) = jsSourceFailure(raw, sourceKey)
    override val id: String get() = "js_$sourceKey"
    val isUserImported: Boolean get() = importedClassName != null
    val supportsImportedLogin: Boolean get() = isUserImported && importedAccount
    override val supportsDiscoverMetadata: Boolean get() = sourceKey != "hitomi"
    override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
        try {
            val result = callJsWithRetry("typeof src.discoverMetadata === 'function' ? src.discoverMetadata(${q(bookId)}) : src.comic?.loadInfo(${q(bookId)})")
            if (result?.optBoolean("ok") != true) SourceResult.Error(sourceFailure(result?.optString("error") ?: tr("轻量元数据暂时不可用")))
            else SourceResult.Success(sourceBook(result.optJSONObject("data") ?: JSONObject(), bookId))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { SourceResult.Error(SourceException.Unknown(tr("轻量元数据加载失败"), e)) }
    }

    private val discoverBridge by lazy { context.assets.open("venera/discover_bridge.js").bufferedReader().use { it.readText() } }
    private suspend fun discoverCall(request: JSONObject): JSONObject? = callJsWithRetry(
        "(() => { $discoverBridge; return __cialloDiscover(src, $request); })()")

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<com.example.discover.DiscoverCatalog> =
        withContext(Dispatchers.IO) {
            try {
                val canResolve = resolveDynamic && !needsSignIn()
                val result = discoverCall(JSONObject().put("catalogOnly", true).put("resolveDynamic", canResolve))
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("书源目录无响应")))
                if (!result.optBoolean("ok")) return@withContext SourceResult.Error(sourceFailure(result.optString("error")))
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
                if (!result.optBoolean("ok")) return@withContext SourceResult.Error(sourceFailure(result.optString("error")))
                SourceResult.Success(JsDiscoverAdapter.page(result.optJSONObject("data") ?: JSONObject(), id, query))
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
        supportDownload = true,
        supportComic = true,
        searchRequiresLogin = loginRequired && sourceKey !in setOf("ikmmh", "vomic"),
        downloadRequiresLogin = loginRequired && sourceKey != "ikmmh"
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
    private var chapterCacheEpoch = 0L
    private fun invalidateChapterCache() {
        synchronized(chapterCacheMonitor) {
            chapterCacheEpoch++
            chapterCache.clear()
            detailCache.clear()
            // Image configuration may contain the old account's authorization headers.
            imageConfigCache.clear()
        }
    }

    private val imageConfigCache = JsChapterImageCache()
    @Volatile private var hasImageHook: Boolean? = null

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
            ).also { engine = it }
            if (!engineInitialized) {
                val shape = runtime.call("typeof src.comic?.onImageLoad === 'function'")?.let(::JSONObject)
                if (shape?.optBoolean("ok") == true) hasImageHook = shape.optBoolean("data")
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

    private suspend fun callJs(jsCall: String): JSONObject? {
        val epoch = synchronized(chapterCacheMonitor) { chapterCacheEpoch }
        val raw = getEngine().call(jsCall) ?: return null
        return try {
            JSONObject(raw).also { result ->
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
    private suspend fun callJsWithRetry(jsCall: String): JSONObject? {
        var result = callJs(jsCall)
        // These adapters already handle complete GET retries, multiple origins or manual verification.
        if (sourceKey in setOf("pufei", "bilimanga", "nineteen", "aimanhua", "mycomic")) return result
        val err = result?.optString("error", "") ?: ""
        if (jsAccessDenied(err)) return result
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
            result = callJs(jsCall)
        }
        return result
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> =
        withContext(Dispatchers.IO) {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            if (!capabilities.supportSearch) return@withContext SourceResult.Error(SourceException.ParseError(tr("该源未提供搜索接口")))
            try {
                val expression = if (sourceKey == "aimanhua" && !isUserImported) {
                    // Do not share signed rule data with imported/remote scripts with the same key.
                    val officialClass = if (apkOwnsAiManhuaSearch) {
                        com.example.source.sync.ManagedSourceCatalogRegistry.currentAiManhuaSearch()?.resultClass
                    } else null
                    if (officialClass == null) "src.loadSearchPages(${q(keyword)})"
                    else "src.loadSearchPages(${q(keyword)}, ${q(officialClass)})"
                } else "CialloSourceResponse.search(src, ${q(keyword)})"
                var obj = callJsWithRetry(expression)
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
                    // 号码牌直达：源搜索接口报错（部分源对纯数字 ID 无搜索结果甚至报错）时，按 ID 直接加载详情
                    numericIdFallback(keyword)?.let {
                        return@withContext SourceResult.Success(listOf(it))
                    }
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val comics = JsSourcePayload.requiredArray(obj.optJSONObject("data"), "comics")
                val books = (0 until comics.length()).mapNotNull { i ->
                    val c = comics.optJSONObject(i) ?: return@mapNotNull null
                    val id = JsSourcePayload.string(c, "id")
                    val title = JsSourcePayload.string(c, "title")
                    if (id.isBlank() || title.isBlank()) return@mapNotNull null
                    val metadata = JsComicMetadata.book(c, this@JsComicSource.id, id)
                    SearchBook(
                        id = id,
                        sourceId = this@JsComicSource.id,
                        title = title,
                        author = metadata.author,
                        cover = coverUrl(c.optString("cover")),
                        description = c.optString("description", "").ifBlank { null },
                        language = c.optString("language", "").ifBlank { null },
                        comicId = metadata.comicId,
                        format = "漫画",
                        comicInfo = metadata.comicInfo,
                    )
                }
                // 号码牌直达：搜索结果为空且关键词是纯数字号牌时，按 ID 直接加载详情
                if (comics.length() > 0 && books.isEmpty()) throw SourceException.ParseError(tr("源站搜索条目缺少作品编号或标题，请更新书源后重试"))
                if (books.isEmpty()) {
                    numericIdFallback(keyword)?.let {
                        return@withContext SourceResult.Success(listOf(it))
                    }
                }
                SourceResult.Success(books)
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
            metadata.copy(title = title, cover = coverUrl(metadata.cover.orEmpty()), comicId = numericId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("JsComic[$sourceKey]", "号码牌直达尝试失败: ${e.message}")
            null
        }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> =
        withContext(Dispatchers.IO) {
            if (needsSignIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            chapterLoadMutex.withLock {
                val now = android.os.SystemClock.elapsedRealtime()
                val (cached, epoch) = synchronized(chapterCacheMonitor) {
                    chapterCache[bookId]?.takeIf { now - it.savedAt < 60_000 } to chapterCacheEpoch
                }
                if (cached != null) return@withLock SourceResult.Success(cached.chapters)
                val result = loadChapters(bookId)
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

    private suspend fun loadChapters(bookId: String): SourceResult<List<ComicChapter>> =
        withContext(Dispatchers.IO) {
            try {
                val detailEpoch = synchronized(chapterCacheMonitor) { chapterCacheEpoch }
                val obj = callJsWithRetry("src.comic.loadInfo.call(src, ${q(bookId)})")
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val data = obj.optJSONObject("data") ?: return@withContext SourceResult.Error(
                    SourceException.ParseError(tr("JS 源无数据"))
                )
                if (JsSourcePayload.string(data, "title").isBlank()) throw SourceException.ParseError(tr("源站未返回有效作品详情，请更新书源或稍后重试"))
                val chapters = JsSourcePayload.chapters(data)
                var hasExplicitOrder = true
                val list = (0 until chapters.length()).mapNotNull { i ->
                    val c = chapters.optJSONObject(i) ?: return@mapNotNull null
                    val epId = JsSourcePayload.string(c, "id")
                    val title = JsSourcePayload.string(c, "title")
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
                synchronized(chapterCacheMonitor) {
                    if (detailEpoch == chapterCacheEpoch) {
                        detailCache[bookId] = android.os.SystemClock.elapsedRealtime() to sourceBook(data, bookId)
                        while (detailCache.size > 8) detailCache.remove(detailCache.keys.first())
                    }
                }
                if (list.isEmpty() && JsSourcePayload.requiresCatalogue(sourceKey)) {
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
                val obj = callJsWithRetry("src.comic.loadEp.call(src, ${q(pair.first)}, ${q(pair.second)})")
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("JS 源无响应")))
                if (!obj.optBoolean("ok")) {
                    val err = obj.optString("error", "JS 执行失败")
                    return@withContext SourceResult.Error(sourceFailure(err))
                }
                val rawUrls = JsSourcePayload.pages(obj.optJSONObject("data"), isUserImported)
                if (rawUrls.isEmpty()) {
                    SourceResult.Error(SourceException.ParseError(tr("该章节没有可读取的图片")))
                } else if (sourceKey == "hitomi" || sourceKey == "ehentai" || hasImageHook == false) {
                    // Hitomi has constant headers; EH uses lazy page resolution. For sources
                    // with no hook, avoid a QuickJS round-trip and GC for every image.
                    SourceResult.Success(rawUrls.map { JsSourcePayload.pageUrl(it, isUserImported) })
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
        resolveEhentaiImage(url, 0)
    }

    private suspend fun resolveEhentaiImage(url: String, attempt: Int): String? {
        val config = resolveImageConfig("$url\u0001", url)
        val realUrl = config.finalUrl
        if (realUrl == url) {
            // 图片页解析失败（代理抽风/超时），清掉缓存重试拿新链接
            if (attempt < 3) {
                imageConfigCache.remove("$url\u0001", url)
                delay(700L * (attempt + 1))
                return resolveEhentaiImage(url, attempt + 1)
            }
            return null
        }
        if (!realUrl.contains("hath.network")) return realUrl
        // H@H 图床对 OkHttp 握手不友好，改用 Cronet 下载并缓存到本地，阅读器直接加载本地文件
        val cacheDir = File(context.cacheDir, "ehimg").apply { mkdirs() }
        val cacheFile = File(cacheDir, "${realUrl.hashCode().toUInt().toString(16)}.img")
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            val headers = config.headers + mapOf("Referer" to "https://e-hentai.org/")
            val bytes = getEngine().fetchImageBytes(realUrl, headers)
            if (bytes != null && bytes.isNotEmpty()) {
                runCatching { cacheFile.writeBytes(bytes) }
            }
            if ((cacheFile.length() == 0L || !cacheFile.exists()) && attempt < 3) {
                // keystamp 可能过期/代理抽风，重新解析一次拿到新图片链接再下载
                imageConfigCache.remove("$url\u0001", url)
                delay(800L * (attempt + 1))
                return resolveEhentaiImage(url, attempt + 1)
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
        val finalUrl = JsSourcePayload.pageUrl(field("url") ?: url, isUserImported)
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

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> {
        return SourceResult.Error(SourceException.ParseError(tr("JS 漫画源请通过章节下载")))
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

    override suspend fun getCoverHeaders(url: String): Map<String, String> =
        withContext(Dispatchers.IO) {
            val headers = try {
                val obj = callJs(
                    """src.comic && typeof src.comic.onThumbnailLoad === 'function' ? src.comic.onThumbnailLoad.call(src, ${q(url)}) : null"""
                )
                if (obj?.optBoolean("ok") == true) {
                    val data = obj.optJSONObject("data") ?: return@withContext mediaHeaders(url, emptyMap())
                    val merged = LinkedHashMap<String, String>()
                    data.optJSONObject("headers")?.keys()?.forEach { k ->
                        merged[k] = data.optJSONObject("headers")!!.optString(k)
                    }
                    data.optString("referer").ifBlank { null }?.let {
                        merged.putIfAbsent("Referer", it)
                    }
                    merged
                } else {
                    emptyMap()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            mediaHeaders(url, headers)
        }

    private fun coverUrl(raw: String): String? =
        if (isUserImported) ImportedComicSources.mediaUrl(raw) else raw.ifBlank { null }

    private fun sourceBook(data: JSONObject, bookId: String): SearchBook =
        JsComicMetadata.book(data, id, bookId).let { if (isUserImported) it.copy(cover = coverUrl(it.cover.orEmpty())) else it }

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
