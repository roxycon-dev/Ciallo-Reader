package com.example.source.impl

import android.content.Context
import com.example.comments.ChapterCommentSummary
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReplyPage
import com.example.comments.commentPageNumber
import com.example.comments.commentValue
import com.example.comments.requireNumericCommentId
import com.example.data.EncryptedSecretStore
import com.example.i18n.tr
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.data.readImportBytes
import com.example.source.AuthenticationState
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.DetailLink
import com.example.source.DownloadInfo
import com.example.source.LoginCaptchaChallenge
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SharedHttpTransport
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResponse
import com.example.source.SourceResult
import com.example.source.UpdatableNovelSource
import com.example.source.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedNativeNovel

/** 403 READER_TICKET_REQUIRED：站点要求先换读者票据再读正文（见 AliceSwSource.requestReaderTicket）。 */
private class AliceSwReaderTicketRequired : Exception("READER_TICKET_REQUIRED")

internal interface AliceSwAuthStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

private class EncryptedAliceSwAuthStore(context: Context) : AliceSwAuthStore {
    private val delegate by lazy { EncryptedSecretStore(context.applicationContext) }
    override fun read(key: String): String? = delegate.read(key)
    override fun write(key: String, value: String) = delegate.write(key, value)
    override fun remove(key: String) = delegate.remove(key)
}

/**
 * 爱丽丝书屋（发布页 alicesw.net，线路 alicesw*.homes 等）—— 成人向免费小说创作站，
 * 2026-11 起为 Next.js 新站：搜索/详情/目录/正文全部走 /api/v1/… JSON 接口，页面作为
 * 兜底（见 [AliceSwParser] 的契约注释）。作品标识用内部 id，章节标识是 chapter_no。
 *
 * 站点同时运营多条线路，可达性随线路与网络变化，选路交给 [AliceSwEndpoints]：
 * 并行探活 → 首个真实站点线路入选 → 失败线路冷却。发布页（alicesw.net / alicesw.click /
 * alicesw.quest 等）只用于发现新域名，探活时会被明确排除。
 *
 * 该源没有整本文件可下，整本下载走 [com.example.download.AliceSwEpub]：逐章抓正文在
 * 本地按目录打包 EPUB，已下载的章节可以从书架复用。
 */
class AliceSwSource internal constructor(
    context: Context,
    private val endpoints: AliceSwEndpoints = AliceSwEndpoints(context),
    client: OkHttpClient? = null,
    private val authStore: AliceSwAuthStore = EncryptedAliceSwAuthStore(context),
) : ComicSource, UpdatableNovelSource {

    constructor(
        context: Context,
        endpoints: AliceSwEndpoints = AliceSwEndpoints(context),
        client: OkHttpClient? = null,
    ) : this(context, endpoints, client, EncryptedAliceSwAuthStore(context))

    override val id: String = SOURCE_ID
    override val name: String = "爱丽丝书屋"
    override val supportsNovelComments: Boolean = true

    // 纯文字站：在线阅读与整本 EPUB 打包都可用，没有图片章节，不参与漫画分类。
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = true,
        supportEbook = true,
        supportOnlineText = true
    )

    private val hasCustomClient: Boolean = client != null
    private val appContext: Context = context.applicationContext

    private val http: OkHttpClient = client ?: SharedHttpTransport.builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val publicBookMetadataHttp by lazy {
        http.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).build()
    }

    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private suspend fun managedPublicHost(): String {
        endpoints.currentBase()?.let { base ->
            runCatching { base.toHttpUrl().host }.getOrNull()?.let { return it }
        }
        return com.example.library.AliceSwNodeManager.getSelectedHost(appContext)
    }
    private val managedPublicMetadata by lazy { AliceSwManagedPublicMetadata(client) { managedPublicHost() } }
    private val managedPublicHeat by lazy { AliceSwManagedPublicHeat(client) { managedPublicHost() } }
    private val catalogMutex = Mutex()

    private data class CatalogCache(val base: String, val rules: ManagedNativeNovel?, val catalog: DiscoverCatalog)
    @Volatile private var catalogCache: CatalogCache? = null

    private val resolvedBookIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal data class ReaderTicket(val base: String, val token: String, val expiresAt: Long)

    private val instanceTicketMutex = Mutex()

    @Volatile
    private var instanceReaderTicket: ReaderTicket? = null

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = result {
        val profile = rules()
        profile?.forOperation("search")?.let { return@result managedPublicMetadata.search(keyword, it) }
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList()
        val encoded = java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val base = baseUrlOrThrow()
        val json = optionalApi { JSONObject(fetch("$base/api/v1/search?q=$encoded&page_size=20")) }
        if (json != null && json.optJSONObject("data") != null) {
            return@result AliceSwParser.searchFromApi(json, id, base, profile)
        }
        // 接口不可用（改版/线路只挂了旧版页面）时退回搜索页 HTML
        AliceSwParser.booksFromHtml(fetch("/search?q=$encoded"), id, base)
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = result {
        val id = requireBookId(bookId)
        val profile = rules()
        val (json, base) = bookMetadata(id, directory = false)
        AliceSwParser.detailFromApi(json, this@AliceSwSource.id, base, profile)
    }

    override suspend fun refreshNovelDetail(bookId: String): SourceResult<SearchBook> = getDetail(bookId)

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> = result {
        val active = rules()?.forOperation("discover")
        if (active != null) {
            // A metadata endpoint failure cannot remove the separately available native heat feed.
            // Report only fixed feed descriptors in this fallback, not results or private categories.
            try {
                return@result managedPublicMetadata.catalog(active)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@result AliceSwDiscover.catalog(null)
            }
        }
        val base = baseUrlOrThrow()
        catalogFor(base, force = true, rules = null)
    }

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = result {
        val active = rules()?.forOperation("discover")
        if (active != null) {
            if (!aliceSwUsesNativeHeat(query)) return@result managedPublicMetadata.discover(query, active)
            if (active[AliceSwManagedPublicHeat.HEAT_CLASS] != null) {
                return@result managedPublicHeat.discover(query, active)
            }
        }
        val base = baseUrlOrThrow()
        val catalog = catalogFor(base, force = false, rules = null)
        // On a governed profile, keep only the fixed legacy heat entrypoint. A cursor issued
        // by the anonymous JSON handler must not become a request on the native client.
        val nativeQuery = if (active == null) query else aliceSwNativeHeatQuery(query)
        val target = AliceSwDiscover.route(base, nativeQuery) ?: return@result AliceSwDiscover.notice()
        val raw = fetch(absoluteUrl(base, target.url))
        if (target.json) {
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw SourceException.ParseError("爱丽丝书屋接口返回了网页而非数据")
            val data = json.optJSONObject("data")
                ?: throw SourceException.ParseError("爱丽丝书屋接口返回缺少数据")
            val entries = AliceSwDiscover.entriesFromApi(data, id, base, target.ranked, query.offset)
            val next = AliceSwDiscover.nextApiUrl(target.url, data)
            DiscoverPage(
                entries = entries,
                hasMore = next != null,
                nextCursor = next,
                catalog = catalog,
                native = true,
                notice = if (entries.isEmpty()) "源站没有返回这个栏目的作品" else null
            )
        } else {
            val entries = AliceSwDiscover.entriesFromHtml(raw, id, base, target.ranked, query.offset)
            val next = AliceSwDiscover.nextPageHtml(raw, target.url)
            DiscoverPage(
                entries = entries,
                hasMore = next != null,
                nextCursor = next,
                catalog = catalog,
                native = true,
                notice = if (entries.isEmpty()) "源站没有返回这个栏目的作品" else null
            )
        }
    }

    /** 分类目录来自 /api/v1/categories；10 分钟内复用，避免每次切栏目都重拉。 */
    private suspend fun catalogFor(base: String, force: Boolean, rules: ManagedNativeNovel?): DiscoverCatalog = catalogMutex.withLock {
        val cached = catalogCache
        if (!force && cached != null && cached.base == base && cached.rules == rules &&
            System.currentTimeMillis() - catalogFetchedAt < CATALOG_TTL_MS
        ) return@withLock cached.catalog
        val categoriesJson = optionalApi { fetch("$base/api/v1/categories") }
        val catalog = AliceSwDiscover.catalog(categoriesJson, rules)
        catalogCache = CatalogCache(base, rules, catalog)
        catalogFetchedAt = System.currentTimeMillis()
        catalog
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = result {
        val id = requireBookId(bookId)
        val profile = rules()
        val (json, _) = bookMetadata(id, directory = true)
        if (json.optJSONArray(profile?.get("catalogListKey") ?: "data") == null)
            throw SourceException.ParseError(tr("爱丽丝书屋返回的目录格式无法识别。"))
        AliceSwParser.chaptersFromApi(json, this@AliceSwSource.id, profile)
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        result {
            val chapter = if (runCatching { requireChapterId(chapterId) }.isSuccess) {
                getChapterComments(bookId, chapterId, null)
            } else null
            val book = getBookReviews(bookId, null)
            val chapterPage = chapter?.getOrNull()
            val bookPage = book.getOrNull()
            if (chapterPage == null && bookPage == null) (chapter ?: book).commentValue()
            ChapterCommentSummary(
                id, name, bookId, chapterId,
                chapterCommentCount = chapterPage?.totalCount ?: 0,
                bookReviewCount = bookPage?.totalCount ?: 0,
            )
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> =
        result {
            val page = commentPageNumber(cursor, name)
            loadComments("?target_type=chapter&target_id=${requireChapterId(chapterId)}", page).comments(id)
        }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> = result {
        val page = commentPageNumber(cursor, name)
        val cachedBase = endpoints.currentBase()
        val targetId = AliceSwParser.internalIdForBookNo(bookId) ?: when {
            AliceSwParser.isBookId(bookId) -> cachedBase?.let { resolvedBookIds["$it:$bookId"] } ?: bookId
            bookId.matches(Regex("[a-zA-Z0-9_-]{1,64}")) ->
                resolveInternalId(cachedBase ?: baseUrlOrThrow(), bookId)
            else -> bookId
        }
        val comments = try {
            loadComments("?target_type=book&target_id=${requireBookId(targetId)}", page)
        } catch (missing: SourceException.BookNotFound) {
            if (targetId != bookId) throw missing
            val base = endpoints.currentBase() ?: baseUrlOrThrow()
            val resolved = resolveInternalId(base, targetId)
            if (resolved == targetId) throw missing
            loadComments("?target_type=book&target_id=${requireBookId(resolved)}", page)
        }
        comments.comments(id)
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = result {
        val page = commentPageNumber(cursor, name)
        val commentNo = requireNumericCommentId(commentId, name)
        loadComments("/$commentNo/replies", page).replies()
    }

    private suspend fun loadComments(path: String, page: Int): AliceSwComments {
        val separator = if (path.startsWith('?')) '&' else '?'
        val (raw, base) = fetchOnMirror("/api/v1/comments$path${separator}page=$page&page_size=20")
        return AliceSwComments(raw, base, page)
    }

    private suspend fun bookMetadata(id: String, directory: Boolean): Pair<JSONObject, String> = try {
        loadMetadata(id, directory)
    } catch (missing: SourceException.BookNotFound) {
        val base = AliceSwOfficialMetadata.origin(endpoints.currentBase()).toString().trimEnd('/')
        val resolved = resolveInternalId(base, id)
        if (resolved == id) throw missing
        loadMetadata(resolved, directory)
    }

    private suspend fun loadMetadata(id: String, directory: Boolean): Pair<JSONObject, String> {
        if (!isLoggedIn()) return requestBookMetadata(id, directory)
        // Keep the existing account route, including its original preflight refresh.
        // Only its metadata GET gains the refusal/non-redirect policy below.
        val base = baseUrlOrThrow()
        val path = "/api/v1/books/$id" + if (directory) "/chapters" else ""
        val raw = fetch(base + path, metadataId = id, metadataBase = base)
        return parseBookMetadata(raw, id, base.toHttpUrl()) to base
    }

    private fun allowMirrorFailover(): Boolean {
        if (!hasCustomClient) return true
        val host = endpoints.currentBase()?.let { runCatching { it.toHttpUrl().host }.getOrNull() }
        return host == null || com.example.library.AliceSwNodeManager.isKnownHost(appContext, host)
    }

    /** Ordinary public request only. It never accesses or reuse the App's account store. */
    private suspend fun requestBookMetadata(id: String, directory: Boolean): Pair<JSONObject, String> {
        val canFailover = allowMirrorFailover()
        if (canFailover && endpoints.currentBase() == null) {
            endpoints.baseUrl()
        }
        var lastError: Exception? = null
        val maxAttempts = if (canFailover) 3 else 1
        for (attempt in 0 until maxAttempts) {
            val selected = if (attempt == 0) {
                endpoints.currentBase() ?: endpoints.baseUrl(forceRefresh = false)
            } else {
                endpoints.baseUrl(forceRefresh = true)
            }
            val base = AliceSwOfficialMetadata.origin(selected)
            val baseUrl = base.toString().trimEnd('/')
            val target = base.newBuilder().encodedPath("/api/v1/books/$id")
                .apply { if (directory) addPathSegment("chapters") }.build()
            val request = Request.Builder().url(target)
                .header("User-Agent", USER_AGENT).header("Accept", "application/json")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .header("Referer", "$baseUrl/")
                .get().build()
            try {
                val raw = publicBookMetadataHttp.newCall(request).executeCancellable().use { response ->
                    readBookMetadataResponse(response, target, id, base)
                }
                return parseBookMetadata(raw, id, base) to baseUrl
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException.BookNotFound) {
                throw e
            } catch (e: SourceException.ParseError) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt + 1 >= maxAttempts) throw e
                endpoints.reportFailure(baseUrl)
            }
        }
        throw requireNotNull(lastError)
    }

    private fun readBookMetadataResponse(response: okhttp3.Response, target: HttpUrl, id: String, base: HttpUrl): String {
        fun reject(barrier: AliceSwOfficialMetadata.Barrier): Nothing =
            throw AliceSwOfficialMetadata.failure(barrier, base, AliceSwParser.bookNoFor(id))
        AliceSwOfficialMetadata.status(response.code, response.header("cf-mitigated"))?.let(::reject)
        if (response.code == 404) throw SourceException.BookNotFound
        if (response.request.url != target) reject(AliceSwOfficialMetadata.Barrier.REDIRECT)
        if (!response.isSuccessful)
            throw SourceException.NetworkError(tr("爱丽丝书屋暂时无法返回资料（HTTP %d）。").format(response.code))
        return response.body?.byteStream()?.use { it.readImportBytes(8 * 1024 * 1024) }
            ?.toString(Charsets.UTF_8)?.trim().orEmpty()
    }

    private fun parseBookMetadata(body: String, id: String, base: HttpUrl): JSONObject {
        fun reject(barrier: AliceSwOfficialMetadata.Barrier): Nothing =
            throw AliceSwOfficialMetadata.failure(barrier, base, AliceSwParser.bookNoFor(id))
        if (body.startsWith('<')) AliceSwOfficialMetadata.htmlBarrier(body.take(65_536))?.let(::reject)
        val json = try {
            JSONObject(body)
        } catch (_: org.json.JSONException) {
            throw SourceException.ParseError(tr("爱丽丝书屋返回的资料格式无法识别。"))
        }
        AliceSwOfficialMetadata.jsonBarrier(json)?.let(::reject)
        return json
    }

    override val supportsInlineArtwork = true

    override suspend fun getChapterText(chapterId: String) = getChapterContent(chapterId).map { it.text }

    override suspend fun getChapterContent(chapterId: String): SourceResult<com.example.source.NovelChapterContent> = result {
        val id = requireChapterId(chapterId)
        val maxMirrorRounds = if (allowMirrorFailover()) 3 else 1
        var lastError: Exception? = null
        for (mirrorAttempt in 0 until maxMirrorRounds) {
            val base = endpoints.baseUrl(forceRefresh = mirrorAttempt > 0)
                ?: throw SourceException.NetworkError("爱丽丝书屋当前所有线路都无法连接，请稍后重试")
            try {
                // On production instances, proactively obtain a shared reader ticket once before
                // fetching chapters so parallel EPUB downloads don't stampede 403s on cold start.
                if (!hasCustomClient && cachedReaderTicket(base) == null) {
                    requestReaderTicket(base, staleToken = null)
                }
                for (attempt in 0..1) {
                    val activeBase = if (attempt == 0) base else baseUrlOrThrow()
                    val ticket = cachedReaderTicket(activeBase)
                    try {
                        val raw = try {
                            request("$activeBase/api/v1/chapters/$id", activeBase, extraHeaders = readerHeaders(ticket))
                        } catch (_: SourceException.BookNotFound) {
                            null
                        }
                        if (raw != null) {
                            val json = try {
                                JSONObject(raw)
                            } catch (_: org.json.JSONException) {
                                throw SourceException.ParseError(tr("爱丽丝书屋返回的章节格式无法识别。"))
                            }
                            return@result AliceSwParser.chapterFromApi(json, ticket, rules(), activeBase)
                        }
                        // 接口不可用时退回服务端渲染正文页（/read/{chapter_no}）
                        return@result AliceSwParser.chapterFromHtml(request("$activeBase/read/$id", activeBase), activeBase)
                    } catch (e: AliceSwReaderTicketRequired) {
                        clearReaderTicket(activeBase, ticket)
                        if (attempt == 1) {
                            throw SourceException.NetworkError("爱丽丝书屋读者校验未通过，请稍后重试")
                        }
                        requestReaderTicket(activeBase, staleToken = ticket)
                            ?: throw SourceException.ParseError("爱丽丝书屋当前线路不支持读者校验，请稍后重试")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException.BookNotFound) {
                throw e
            } catch (e: SourceException.LoginError) {
                throw e
            } catch (e: SourceException.ParseError) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (mirrorAttempt + 1 >= maxMirrorRounds) throw e
                clearReaderTicket(base, null)
                endpoints.reportFailure(base)
                kotlinx.coroutines.delay(400L * (mirrorAttempt + 1))
            }
        }
        throw lastError ?: SourceException.ParseError("爱丽丝书屋正文加载失败，请稍后重试")
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError("爱丽丝书屋是文字小说源，请使用小说阅读器"))

    /** 站点没有整本文件：返回带标记的地址，由下载器逐章抓取后在本地打包 EPUB。 */
    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> = result {
        val id = requireBookId(bookId)
        val base = baseUrlOrThrow()
        // The download request already carries the display title. Resolving this marker needs no detail request.
        DownloadInfo(
            url = "$base/ciallo-epub/$id#$EPUB_MARKER",
            fileName = "$id.epub",
            format = "epub",
            referer = "$base/"
        )
    }

    override suspend fun getShareUrl(bookId: String): String? {
        if (!AliceSwParser.isBookId(bookId)) return null
        val base = endpoints.currentBase() ?: runCatching { endpoints.baseUrl() }.getOrNull() ?: return null
        val bookNo = AliceSwParser.bookNoFor(bookId) ?: runCatching {
            getDetail(bookId).getOrNull()?.let { AliceSwParser.bookNoFor(it.id) }
        }.getOrNull() ?: return null
        return DetailLink.valid("$base/books/$bookNo")
    }

    @Volatile
    private var captchaSessionBase: String? = null

    @Volatile
    private var captchaSessionCookie: String? = null

    override val loginRequiresCaptcha: Boolean = true

    override val loginUsesBearerToken: Boolean = true

    override suspend fun fetchLoginCaptcha(): SourceResult<LoginCaptchaChallenge> = withContext(Dispatchers.IO) {
        try {
            val base = baseUrlOrThrow()
            val req = Request.Builder()
                .url("$base/api/v1/auth/captcha")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", base)
                .header("Referer", "$base/")
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            http.newCall(req).executeCancellable().use { response ->
                val text = response.body?.byteStream()?.use { it.readImportBytes(256 * 1024) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                if (!response.isSuccessful) {
                    return@withContext SourceResult.Error(
                        SourceException.NetworkError("获取图片验证码失败（HTTP ${response.code}）")
                    )
                }
                val sessionCookie = response.headers("Set-Cookie")
                    .map { it.substringBefore(';').trim() }
                    .filter { it.contains('=') }
                    .joinToString("; ")
                    .ifBlank { null }
                val data = JSONObject(text).optJSONObject("data")
                    ?: return@withContext SourceResult.Error(SourceException.ParseError("爱丽丝书屋未返回验证码数据"))
                val captchaId = data.optString("captcha_id").trim()
                val rawImage = data.optString("image").trim()
                val base64Payload = rawImage.substringAfter("base64,", rawImage).trim()
                val imageBytes = if (base64Payload.isNotEmpty()) {
                    android.util.Base64.decode(base64Payload, android.util.Base64.DEFAULT)
                } else ByteArray(0)
                if (captchaId.isBlank() || imageBytes.isEmpty()) {
                    return@withContext SourceResult.Error(SourceException.ParseError("爱丽丝书屋验证码格式无效"))
                }
                captchaSessionBase = base
                captchaSessionCookie = sessionCookie
                SourceResult.Success(LoginCaptchaChallenge(id = captchaId, imageBytes = imageBytes, maxLength = 4))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.NetworkError("获取图片验证码失败，请稍后重试", e))
        }
    }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> = withContext(Dispatchers.IO) {
        try {
            val rawCookie = credential.cookie?.trim().orEmpty()
            if (rawCookie.isNotBlank()) {
                val (pastedAccess, pastedRefresh) = parsePastedTokens(rawCookie)
                if (pastedAccess == null && pastedRefresh == null) {
                    return@withContext SourceResult.Error(
                        SourceException.LoginError(
                            SourceException.LoginFailureKind.CREDENTIALS,
                            "爱丽丝书屋使用 localStorage 中的 JWT（Authorization: Bearer）鉴权，不使用 Cookie；请粘贴 access_token / refresh_token，或改用「账号密码 + 图片验证码」登录"
                        )
                    )
                }
                val base = baseUrlOrThrow()
                if (pastedRefresh != null && (pastedAccess == null || isJwtExpired(pastedAccess))) {
                    val refreshed = refreshTokensRaw(base, pastedRefresh)
                        ?: return@withContext SourceResult.Error(
                            SourceException.LoginError(
                                SourceException.LoginFailureKind.CREDENTIALS,
                                "refresh_token 无效或已过期，请重新获取或使用账号密码登录"
                            )
                        )
                    authStore.remove(SECRET_COOKIE)
                    authStore.write(SECRET_ACCESS_TOKEN, refreshed.first)
                    authStore.write(SECRET_REFRESH_TOKEN, refreshed.second ?: pastedRefresh)
                    return@withContext SourceResult.Success(true)
                }
                val candidateAccess = requireNotNull(pastedAccess)
                if (verifyAccessToken(base, candidateAccess)) {
                    authStore.remove(SECRET_COOKIE)
                    authStore.write(SECRET_ACCESS_TOKEN, candidateAccess)
                    if (pastedRefresh != null) {
                        authStore.write(SECRET_REFRESH_TOKEN, pastedRefresh)
                    } else {
                        authStore.remove(SECRET_REFRESH_TOKEN)
                    }
                    return@withContext SourceResult.Success(true)
                }
                if (pastedRefresh != null) {
                    val refreshed = refreshTokensRaw(base, pastedRefresh)
                    if (refreshed != null) {
                        authStore.remove(SECRET_COOKIE)
                        authStore.write(SECRET_ACCESS_TOKEN, refreshed.first)
                        authStore.write(SECRET_REFRESH_TOKEN, refreshed.second ?: pastedRefresh)
                        return@withContext SourceResult.Success(true)
                    }
                }
                return@withContext SourceResult.Error(
                    SourceException.LoginError(
                        SourceException.LoginFailureKind.CREDENTIALS,
                        "access_token 无效或已过期（有效期仅 2 小时），请同时提供 refresh_token 或改用账号密码登录"
                    )
                )
            }

            val email = credential.username?.trim().orEmpty()
            val password = credential.password.orEmpty()
            if (email.isBlank() || password.isBlank()) {
                return@withContext SourceResult.Error(
                    SourceException.LoginError(
                        SourceException.LoginFailureKind.CREDENTIALS,
                        "请输入邮箱和密码，或粘贴登录令牌/Cookie"
                    )
                )
            }
            val captchaId = credential.extraData[LoginCredential.EXTRA_CAPTCHA_ID]?.trim().orEmpty()
            val captchaAnswer = credential.extraData[LoginCredential.EXTRA_CAPTCHA_ANSWER]?.trim().orEmpty().uppercase()
            if (captchaId.isBlank() || captchaAnswer.isBlank()) {
                return@withContext SourceResult.Error(
                    SourceException.LoginError(
                        SourceException.LoginFailureKind.NEEDS_VERIFICATION,
                        "请输入图片验证码"
                    )
                )
            }
            val base = captchaSessionBase ?: baseUrlOrThrow()
            val sessionCookie = captchaSessionCookie
            captchaSessionCookie = null
            val payload = JSONObject()
                .put("email", email)
                .put("password", password)
                .put("captcha_id", captchaId)
                .put("captcha_answer", captchaAnswer)
                .toString()
            val req = Request.Builder()
                .url("$base/api/v1/auth/login")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", base)
                .header("Referer", "$base/")
                .apply { if (!sessionCookie.isNullOrBlank()) header("Cookie", sessionCookie) }
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            http.newCall(req).executeCancellable().use { response ->
                val text = response.body?.byteStream()?.use { it.readImportBytes(256 * 1024) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull()
                if (!response.isSuccessful) {
                    val serverMsg = json?.optString("error")?.ifBlank { json.optString("message") }.orEmpty()
                    val apiCode = json?.optString("message").orEmpty()
                    val kind = when {
                        apiCode.contains("CAPTCHA", ignoreCase = true) ||
                            serverMsg.contains("验证码") -> SourceException.LoginFailureKind.NEEDS_VERIFICATION
                        response.code == 429 -> SourceException.LoginFailureKind.RATE_LIMITED
                        response.code >= 500 -> SourceException.LoginFailureKind.SERVER_ERROR
                        else -> SourceException.LoginFailureKind.CREDENTIALS
                    }
                    return@withContext SourceResult.Error(
                        SourceException.LoginError(
                            kind,
                            serverMsg.ifBlank { "爱丽丝书屋登录失败（HTTP ${response.code}）" }
                        )
                    )
                }
                val data = json?.optJSONObject("data")
                val tokenObj = data?.optJSONObject("tokens") ?: data
                val accessToken = tokenObj?.optString("access_token")?.takeIf { it.isNotBlank() }
                    ?: data?.optString("access_token")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("access_token")?.takeIf { it.isNotBlank() }
                    ?: return@withContext SourceResult.Error(
                        SourceException.LoginError(
                            SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE,
                            "登录成功但未返回访问令牌"
                        )
                    )
                val refreshToken = tokenObj?.optString("refresh_token")?.takeIf { it.isNotBlank() }
                    ?: data?.optString("refresh_token")?.takeIf { it.isNotBlank() }
                // A new session must never refresh using the previous account's token.
                tokenRefreshMutex.withLock {
                    authStore.remove(SECRET_COOKIE)
                    if (refreshToken == null) authStore.remove(SECRET_REFRESH_TOKEN)
                    else authStore.write(SECRET_REFRESH_TOKEN, refreshToken)
                    authStore.write(SECRET_ACCESS_TOKEN, accessToken)
                }
                SourceResult.Success(true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException.NetworkError) {
            SourceResult.Error(SourceException.LoginError(SourceException.LoginFailureKind.NETWORK, e.errorMsg, e))
        } catch (e: Exception) {
            SourceResult.Error(
                SourceException.LoginError(
                    SourceException.LoginFailureKind.NETWORK,
                    e.message ?: "爱丽丝书屋登录失败",
                    e
                )
            )
        }
    }

    override suspend fun logout() {
        authStore.remove(SECRET_ACCESS_TOKEN)
        authStore.remove(SECRET_REFRESH_TOKEN)
        authStore.remove(SECRET_COOKIE)
    }

    override suspend fun isLoggedIn(): Boolean {
        val refresh = authStore.read(SECRET_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
        if (refresh != null) return true
        val access = authStore.read(SECRET_ACCESS_TOKEN)?.takeIf { it.isNotBlank() } ?: return false
        return !isJwtExpired(access, skewMs = 0L)
    }

    override suspend fun getAuthenticationState(): AuthenticationState =
        if (isLoggedIn()) AuthenticationState.Authenticated else AuthenticationState.NotRequired

    override suspend fun getRegistrationUrl(): String =
        (endpoints.currentBase() ?: "https://${AliceSwEndpoints.configuredHosts().firstOrNull() ?: "www.alicesw.homes"}") + "/register"

    private suspend fun verifyAccessToken(base: String, accessToken: String): Boolean {
        val req = Request.Builder()
            .url("$base/api/v1/users/me")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Origin", base)
            .header("Referer", "$base/")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return try {
            http.newCall(req).executeCancellable().use { response ->
                response.isSuccessful
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun refreshTokensRaw(base: String, refreshToken: String): Pair<String, String?>? {
        val payload = JSONObject().put("refresh_token", refreshToken).toString()
        val req = Request.Builder()
            .url("$base/api/v1/auth/refresh")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Origin", base)
            .header("Referer", "$base/")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return try {
            http.newCall(req).executeCancellable().use { response ->
                if (!response.isSuccessful) {
                    if (response.code in setOf(400, 401, 403)) {
                        authStore.remove(SECRET_ACCESS_TOKEN)
                        authStore.remove(SECRET_REFRESH_TOKEN)
                    }
                    return null
                }
                val text = response.body?.byteStream()?.use { it.readImportBytes(256 * 1024) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                val data = JSONObject(text).optJSONObject("data") ?: return null
                val tokenObj = data.optJSONObject("tokens") ?: data
                val nextAccess = tokenObj.optString("access_token").takeIf { it.isNotBlank() }
                    ?: data.optString("access_token").takeIf { it.isNotBlank() }
                    ?: return null
                val nextRefresh = tokenObj.optString("refresh_token").takeIf { it.isNotBlank() }
                    ?: data.optString("refresh_token").takeIf { it.isNotBlank() }
                nextAccess to nextRefresh
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun refreshTokenLocked(base: String, failedAccessToken: String?): Boolean =
        tokenRefreshMutex.withLock {
            val currentAccess = authStore.read(SECRET_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
            if (currentAccess != null && currentAccess != failedAccessToken && !isJwtExpired(currentAccess)) {
                return@withLock true
            }
            val currentRefresh = authStore.read(SECRET_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
                ?: return@withLock false
            val refreshed = refreshTokensRaw(base, currentRefresh) ?: return@withLock false
            authStore.write(SECRET_ACCESS_TOKEN, refreshed.first)
            refreshed.second?.let { authStore.write(SECRET_REFRESH_TOKEN, it) }
            true
        }

    /** 目录/详情接口只认内部 id：旧条目若存的是公开书号，404 时从详情页内嵌数据换回内部 id 再重试一次。 */
    private suspend fun resolveInternalId(base: String, bookId: String): String {
        AliceSwParser.internalIdForBookNo(bookId)?.let { return it }
        resolvedBookIds["$base:$bookId"]?.let { return it }
        val html = fetch("/books/$bookId")
        val internal = AliceSwParser.internalIdFromHtml(html, bookId) ?: return bookId
        resolvedBookIds["$base:$bookId"] = internal
        return internal
    }

    private fun currentReaderTicket(base: String): ReaderTicket? =
        if (hasCustomClient) instanceReaderTicket else sharedTickets[base]

    private fun saveReaderTicket(base: String, ticket: ReaderTicket) {
        if (hasCustomClient) instanceReaderTicket = ticket else sharedTickets[base] = ticket
    }

    private fun clearReaderTicket(base: String, expectedToken: String?) {
        if (hasCustomClient) {
            if (expectedToken == null || instanceReaderTicket?.token == expectedToken) instanceReaderTicket = null
        } else {
            val existing = sharedTickets[base] ?: return
            if (expectedToken == null || existing.token == expectedToken) sharedTickets.remove(base, existing)
        }
    }

    private fun cachedReaderTicket(base: String): String? {
        val ticket = currentReaderTicket(base) ?: return null
        return ticket.token.takeIf {
            ticket.base == base && System.currentTimeMillis() < ticket.expiresAt - READER_TICKET_SKEW_MS
        }
    }

    private fun readerHeaders(ticket: String?): Map<String, String> =
        if (ticket.isNullOrBlank()) emptyMap()
        else mapOf("X-Reader-Token" to ticket, "X-Reader-Shield" to "1")

    /**
     * 2026-12 起站点启用 antiBookSource：/api/v1/chapters/{no} 需要读者票据。
     * 先 POST /api/v1/reader/ticket 提交 {ts, nonce, sig}（sig 见 AliceSwParser.readerTicketProof），
     * 换回 token 后在章节请求带 X-Reader-Token + X-Reader-Shield: 1。旧线路 404 时返回 null。
     */
    private suspend fun requestReaderTicket(base: String, staleToken: String?): String? {
        val lock = if (hasCustomClient) instanceTicketMutex else sharedTicketMutex
        return lock.withLock {
            val cached = currentReaderTicket(base)
            if (cached != null && cached.base == base && cached.token != staleToken &&
                System.currentTimeMillis() < cached.expiresAt - READER_TICKET_SKEW_MS
            ) return@withLock cached.token

            val ts = System.currentTimeMillis() / 1000L
            val nonce = randomNonceHex()
            val sig = AliceSwParser.readerTicketProof(AliceSwParser.READER_CLIENT_ID, ts, nonce)
            val payload = JSONObject().put("ts", ts).put("nonce", nonce).put("sig", sig).toString()
            val req = Request.Builder()
                .url("$base/api/v1/reader/ticket")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", base)
                .header("Referer", "$base/")
                .header("X-Reader-Client", AliceSwParser.READER_CLIENT_ID)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                http.newCall(req).executeCancellable().use { response ->
                    val text = response.body?.byteStream()?.use { it.readImportBytes(256 * 1024) }
                        ?.toString(Charsets.UTF_8).orEmpty()
                    if (response.code == 404) return@withLock null
                    if (response.code == 403 || response.code == 429 || response.code >= 500) {
                        endpoints.reportFailure(base)
                        throw SourceException.NetworkError(
                            "爱丽丝书屋读者校验暂时受限（HTTP ${response.code}），请稍后重试"
                        )
                    }
                    if (!response.isSuccessful) {
                        throw SourceException.NetworkError("爱丽丝书屋读者票据请求失败（HTTP ${response.code}）")
                    }
                    val json = runCatching { JSONObject(text) }.getOrNull()
                    val data = json?.optJSONObject("data")
                    val token = data?.optString("token")?.takeIf { it.isNotBlank() }
                        ?: json?.optString("token")?.takeIf { it.isNotBlank() }
                        ?: throw SourceException.ParseError("爱丽丝书屋读者票据缺少令牌")
                    val expiresIn = data?.optLong("expires_in", 0L)?.takeIf { it > 0L }
                        ?: json?.optLong("expires_in", 0L)?.takeIf { it > 0L }
                        ?: 1200L
                    saveReaderTicket(base, ReaderTicket(base, token, System.currentTimeMillis() + expiresIn * 1000L))
                    token
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                throw e
            } catch (e: java.io.IOException) {
                endpoints.reportFailure(base)
                throw SourceException.NetworkError("爱丽丝书屋读者票据请求失败，请稍后重试", e)
            }
        }
    }

    private suspend fun <T> optionalApi(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException.LoginError) {
        throw e
    } catch (e: SourceException.LoginRequired) {
        throw e
    } catch (e: SourceException.ParseError) {
        if (e.errorMsg.contains("登录") || e.errorMsg.contains("验证或拦截")) throw e
        null
    } catch (_: Exception) {
        null
    }

    private suspend fun baseUrlOrThrow(): String =
        endpoints.baseUrl() ?: throw SourceException.NetworkError("爱丽丝书屋当前所有线路都无法连接，请稍后重试")

    /**
     * 带线路切换的页面抓取：失败一次就换下一条线路重试一次。
     * 404 与解析失败不重试——换线路不会让不存在的章节变成存在。
     */
    private suspend fun fetch(target: String, extraHeaders: Map<String, String> = emptyMap(), metadataId: String? = null, metadataBase: String? = null): String {
        if (metadataId != null) {
            // The caller already selected the route through the baseline account flow.
            // A denied or redirected metadata GET never enters the mirror retry loop.
            return request(target, requireNotNull(metadataBase), metadataId = metadataId)
        }
        return fetchOnMirror(target, extraHeaders).first
    }

    private suspend fun fetchOnMirror(target: String, extraHeaders: Map<String, String> = emptyMap()): Pair<String, String> {
        var last: Exception? = null
        for (attempt in 0..1) {
            val base = endpoints.baseUrl(forceRefresh = attempt > 0)
                ?: throw SourceException.NetworkError("爱丽丝书屋当前所有线路都无法连接，请稍后重试")
            try {
                return request(absoluteUrl(base, target), base, extraHeaders = extraHeaders) to base
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException.BookNotFound) {
                throw e
            } catch (e: SourceException.ParseError) {
                throw e
            } catch (e: SourceException.LoginError) {
                throw e
            } catch (e: AliceSwReaderTicketRequired) {
                throw e
            } catch (e: Exception) {
                last = e
                endpoints.reportFailure(base)
            }
        }
        throw SourceException.NetworkError("爱丽丝书屋连接失败，请稍后重试", last)
    }

    /** 续页游标可能来自已失效的旧线路：只保留路径与查询参数，拉到当前线路上。 */
    private fun absoluteUrl(base: String, target: String): String {
        if (!target.startsWith("http")) return base + target
        val here = runCatching { base.toHttpUrl() }.getOrNull() ?: return target
        val wanted = runCatching { target.toHttpUrl() }.getOrNull() ?: return target
        if (wanted.host == here.host) return target
        return base + wanted.encodedPath + (wanted.encodedQuery?.let { "?$it" } ?: "")
    }

    private suspend fun request(
        url: String,
        base: String,
        allowRefresh: Boolean = true,
        extraHeaders: Map<String, String> = emptyMap(),
        metadataId: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val target = url.toHttpUrl()
        val metadataOrigin = metadataId?.let { base.toHttpUrl() }
        var accessToken = authStore.read(SECRET_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
        val refreshToken = authStore.read(SECRET_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
        if (allowRefresh && refreshToken != null && (accessToken == null || isJwtExpired(accessToken))) {
            if (refreshTokenLocked(base, failedAccessToken = accessToken)) {
                accessToken = authStore.read(SECRET_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
            }
        }
        val request = Request.Builder()
            .url(target)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json,text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", "$base/")
            .apply {
                if (accessToken != null) header("Authorization", "Bearer $accessToken")
                for ((name, value) in extraHeaders) header(name, value)
            }
            .get()
            .build()
        if (metadataId != null && metadataOrigin != null) {
            // The original authorized request point is kept. Do not move this GET to a
            // changed route, auto-follow a response or renew after its explicit refusal.
            if (endpoints.currentBase()?.toHttpUrl() != metadataOrigin)
                throw AliceSwOfficialMetadata.failure(AliceSwOfficialMetadata.Barrier.ORIGIN_CHANGED,
                    metadataOrigin, AliceSwParser.bookNoFor(metadataId))
            return@withContext publicBookMetadataHttp.newCall(request).executeCancellable().use { response ->
                readBookMetadataResponse(response, target, metadataId, metadataOrigin)
            }
        }
        var refreshRetry = false
        val chapter = target.encodedPath.startsWith("/api/v1/chapters/") || target.encodedPath.startsWith("/read/")
        val comments = target.encodedPathSegments.take(3) == listOf("api", "v1", "comments")
        val client = if (chapter || comments) publicBookMetadataHttp else http
        val bodyText = client.newCall(request).executeCancellable().use { response ->
            if (comments) {
                val barrier = AliceSwOfficialMetadata.status(response.code, response.header("cf-mitigated"))
                if (barrier == AliceSwOfficialMetadata.Barrier.VERIFICATION) throw SourceException.LoginError(
                    SourceException.LoginFailureKind.NEEDS_VERIFICATION, "爱丽丝书屋拒绝评论请求或要求验证",
                )
                if (response.code == 429) throw SourceException.LoginError(
                    SourceException.LoginFailureKind.RATE_LIMITED, "爱丽丝书屋评论请求过于频繁",
                )
                if (response.code in 300..399 || response.code == 407 || response.code == 451) {
                    throw SourceException.ParseError("爱丽丝书屋评论请求受限（HTTP ${response.code}）")
                }
            }
            if (response.code == 404) throw SourceException.BookNotFound
            if (response.code == 401) {
                val errBody = response.body?.byteStream()?.use { it.readImportBytes(64 * 1024) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                if (allowRefresh && !authStore.read(SECRET_REFRESH_TOKEN).isNullOrBlank() &&
                    refreshTokenLocked(base, failedAccessToken = accessToken)
                ) {
                    refreshRetry = true
                    return@use ""
                }
                val errJson = runCatching { JSONObject(errBody) }.getOrNull()
                val code = errJson?.optString("code").orEmpty()
                val serverError = errJson?.optString("error")?.ifBlank { errJson.optString("message") }.orEmpty()
                val hint = if (code == "GUEST_LOGIN_REQUIRED" || serverError.contains("免登录")) {
                    "${serverError.ifBlank { "本作品需登录后阅读完整章节" }}，请在「书源管理 → 爱丽丝书屋 → 登录」登录后继续"
                } else {
                    serverError.ifBlank { "爱丽丝书屋需要登录（HTTP 401）" }
                        .let { "$it，请在「书源管理 → 爱丽丝书屋 → 登录」登录后继续" }
                }
                throw SourceException.ParseError(hint)
            }
            if (response.code == 403) {
                val errBody = response.body?.byteStream()?.use { it.readImportBytes(64 * 1024) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                val errCode = runCatching { JSONObject(errBody).optString("code") }.getOrNull().orEmpty()
                if (errCode == "READER_TICKET_REQUIRED") throw AliceSwReaderTicketRequired()
                if (allowMirrorFailover()) {
                    endpoints.reportFailure(base)
                    throw SourceException.NetworkError("爱丽丝书屋拒绝请求（HTTP 403），请稍后重试")
                }
                throw SourceException.LoginError(
                    SourceException.LoginFailureKind.NEEDS_VERIFICATION,
                    "爱丽丝书屋拒绝请求（HTTP 403），请在书源管理登录后重试"
                )
            }
            if (response.code in setOf(407, 429, 451)) {
                endpoints.reportFailure(base)
                throw SourceException.NetworkError("爱丽丝书屋拒绝请求（HTTP ${response.code}），请稍后重试")
            }
            if (chapter) {
                AliceSwOfficialMetadata.status(response.code, response.header("cf-mitigated"))?.let {
                    throw AliceSwOfficialMetadata.failure(it, base.toHttpUrl(), null)
                }
            }
            if (!response.isSuccessful) {
                throw SourceException.NetworkError("爱丽丝书屋返回 HTTP ${response.code}")
            }
            if (response.request.url.host != target.host) {
                throw SourceException.NetworkError("爱丽丝书屋跳转到了站外地址")
            }
            val bytes = response.body?.byteStream()?.use { it.readImportBytes(8 * 1024 * 1024) }
                ?: throw java.io.IOException("爱丽丝书屋返回空响应")
            val body = bytes.toString(Charsets.UTF_8)
            if (chapter) {
                val barrier = if (body.trimStart().startsWith("<")) {
                    AliceSwOfficialMetadata.htmlBarrier(body.take(65_536))
                } else {
                    runCatching { JSONObject(body) }.getOrNull()?.let { json ->
                        if (json.optString("code") == "BOOK_SOURCE_BLOCKED")
                            AliceSwOfficialMetadata.Barrier.VERIFICATION
                        else AliceSwOfficialMetadata.jsonBarrier(json)
                    }
                }
                if (barrier != null) throw AliceSwOfficialMetadata.failure(barrier, base.toHttpUrl(), null)
            }
            SourceResponse.problem(body)?.let { throw SourceException.ParseError(it) }
            body
        }
        if (refreshRetry) return@withContext request(url, base, allowRefresh = false, extraHeaders = extraHeaders)
        bodyText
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
                SourceResult.Error(SourceException.NetworkError("爱丽丝书屋连接失败，请稍后重试", e))
            } catch (e: Exception) {
                SourceResult.Error(SourceException.ParseError(e.message ?: "爱丽丝书屋页面解析失败"))
            }
        }

    private fun requireBookId(bookId: String): String {
        if (!AliceSwParser.isBookId(bookId)) throw SourceException.ParseError("爱丽丝书屋作品标识无效")
        return bookId
    }

    private fun requireChapterId(chapterId: String): String {
        if (!chapterId.matches(Regex("""\d{1,15}"""))) {
            throw SourceException.ParseError("爱丽丝书屋章节标识无效")
        }
        return chapterId
    }

    @Volatile
    private var catalogFetchedAt: Long = 0L

    companion object {
        const val SOURCE_ID = "alicesw"
        const val EPUB_MARKER = "ciallo-alicesw-epub-v1"
        private const val CATALOG_TTL_MS = 10 * 60 * 1000L
        internal const val SECRET_ACCESS_TOKEN = "alicesw:access_token"
        internal const val SECRET_REFRESH_TOKEN = "alicesw:refresh_token"
        internal const val SECRET_COOKIE = "alicesw:cookie"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val tokenRefreshMutex = Mutex()

        internal const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        private const val READER_TICKET_SKEW_MS = 60_000L
        private val READER_TICKET_RANDOM = java.security.SecureRandom()
        private val sharedTicketMutex = Mutex()
        private val sharedTickets = java.util.concurrent.ConcurrentHashMap<String, ReaderTicket>()

        internal fun clearSharedTicketCache() {
            sharedTickets.clear()
        }

        private fun randomNonceHex(): String {
            val bytes = ByteArray(8)
            READER_TICKET_RANDOM.nextBytes(bytes)
            return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        }

        internal fun parseJwtPayload(token: String): JSONObject? {
            val parts = token.trim().split('.')
            if (parts.size != 3) return null
            return runCatching {
                val decoded = android.util.Base64.decode(
                    parts[1],
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                )
                JSONObject(decoded.toString(Charsets.UTF_8))
            }.getOrNull()
        }

        internal fun isJwtExpired(
            token: String,
            nowMs: Long = System.currentTimeMillis(),
            skewMs: Long = 30_000L,
        ): Boolean {
            val exp = parseJwtPayload(token)?.optLong("exp", 0L) ?: return false
            return exp > 0L && exp * 1000L <= nowMs + skewMs
        }

        internal fun parsePastedTokens(raw: String): Pair<String?, String?> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null to null

            if (trimmed.startsWith("{")) {
                val json = runCatching { JSONObject(trimmed) }.getOrNull()
                if (json != null) {
                    val tokens = json.optJSONObject("tokens")
                        ?: json.optJSONObject("data")?.optJSONObject("tokens")
                        ?: json.optJSONObject("data")
                        ?: json.optJSONObject("state")
                        ?: json
                    val access = tokens.optString("access_token").ifBlank { tokens.optString("token") }
                        .takeIf { it.isNotBlank() }
                    val refresh = tokens.optString("refresh_token").takeIf { it.isNotBlank() }
                    if (access != null || refresh != null) return access to refresh
                }
            }

            val stripped = trimmed.removePrefix("Authorization:").removePrefix("authorization:")
                .trim().removePrefix("Bearer ").removePrefix("bearer ").trim()
            if (!stripped.contains('=') && !stripped.contains(';') && stripped.count { it == '.' } == 2) {
                val type = parseJwtPayload(stripped)?.optString("token_type").orEmpty()
                return if (type.equals("refresh", ignoreCase = true)) null to stripped else stripped to null
            }

            var access: String? = null
            var refresh: String? = null
            for (segment in trimmed.split(';', '\n', '&')) {
                val part = segment.trim()
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                val key = part.substring(0, idx).trim().lowercase()
                val value = part.substring(idx + 1).trim()
                    .removePrefix("Bearer ").removePrefix("bearer ").trim()
                if (value.isBlank()) continue
                when (key) {
                    "access_token", "token", "jwt", "authorization" -> access = value
                    "refresh_token" -> refresh = value
                }
            }
            return access to refresh
        }
    }
}
