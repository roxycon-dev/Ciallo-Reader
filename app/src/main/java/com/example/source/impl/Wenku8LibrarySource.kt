package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.comments.NovelCommentCapable
import com.example.comments.Wenku8CommentProvider
import com.example.data.readImportBytes
import com.example.source.*
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedPublicTransfer
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Public Chinese EPUB catalogue. Resolve temporary storage links only when the worker downloads. */
class Wenku8LibrarySource(
    context: Context,
    private val baseUrl: HttpUrl = "https://wenku8.ywy.moe/".toHttpUrl(),
    client: OkHttpClient? = null
) : UpdatableNovelSource, NovelCommentCapable {
    override val id = "wenku8_library"
    override val name = "Wenku8 Library"
    override val supportsNovelComments = true
    private val comments by lazy {
        if (client == null) Wenku8CommentProvider()
        else Wenku8CommentProvider(client, baseUrl, "https://www.wenku8.net/".toHttpUrl())
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) =
        comments.getChapterCommentSummary(bookId, chapterId)

    override suspend fun getBookReviews(bookId: String, cursor: String?) = comments.getBookReviews(bookId, cursor)

    override suspend fun getCommentReplies(bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?) =
        comments.getCommentReplies(bookId, chapterId, commentId, paragraphAnchorId, cursor)

    override suspend fun getShareUrl(bookId: String): String {
        bookUrl(bookId)
        return baseUrl.newBuilder().addPathSegment("books").addPathSegment(bookId).build().toString()
    }
    override suspend fun getCoverHeaders(url: String) = mapOf("Referer" to baseUrl.toString())
    override val capabilities = SourceCapabilities(supportEbook = true)
    private val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS).build())
    private val nativeHttp by lazy { ManagedNativeNovelTransport(setOf(baseUrl.host), client) }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private data class CacheKey(val id: String, val rules: ManagedNativeNovel?)
    private data class Cached(val at: Long, val json: JSONObject)
    private val cache = LruCache<CacheKey, Cached>(16)
    private val mutex = Mutex()

    private fun bookUrl(bookId: String, rules: ManagedNativeNovel? = null): HttpUrl {
        require(bookId.matches(Regex("[1-9][0-9]{0,8}"))) { tr("无效的文库书籍标识") }
        return baseUrl.newBuilder().addPathSegments("api/books").useNativePath(rules, "detailPath").addPathSegment(bookId).build()
    }
    private suspend fun json(url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("Referer", baseUrl.toString()).build()
        return guestNovelIoRetry { http.newCall(request).executeCancellable().use { response ->
            if (!response.isSuccessful) throw SourceException.NetworkError("中文文库返回 HTTP ${response.code}")
            SourceResponse.jsonObject(response.readSourceText())
        } }
    }
    private suspend fun json(url: HttpUrl, rules: ManagedNativeNovel?) =
        if (rules == null || rules.keepsWenku8FixedMetadataRequest) json(url) else nativeHttp.json(url)

    private fun book(data: JSONObject, rules: ManagedNativeNovel? = null, discovered: Boolean = false): SearchBook {
        val bookId = data.optLong("id").toString()
        bookUrl(bookId)
        val discoverTitle = if (discovered) rules?.get("discoverTitleKey")?.let { data.opt(it) as? String } else null
        val title = discoverTitle?.takeIf(String::isNotBlank)
            ?: (data.opt(rules?.get("titleKey") ?: "title") as? String).orEmpty()
        require(title.isNotBlank()) { tr("文库书名为空") }
        val volumes = data.optInt("volumeCount")
        val updated = (data.opt("updatedAt") as? String).orEmpty()
        val intro = (data.opt(rules?.get("detailSynopsisKey") ?: "synopsis") as? String).orEmpty()
        return SearchBook(bookId, id, title, (data.opt(rules?.get("authorKey") ?: "author") as? String).orEmpty(),
            cover = if (rules != null && !rules.keepsWenku8FixedMetadataRequest) null
                else (data.opt("coverUrl") as? String)?.takeIf(String::isNotBlank)?.let { baseUrl.resolve(it)?.toString() },
            format = "epub", language = "中文", size = data.optLong("epubBytes").takeIf { it > 0 },
            description = tr("中文轻小说文库版 EPUB，含插图，下载入书架后阅读。译本信息以书内注明为准。\n") +
                "文库收录 $volumes 卷 · 更新 $updated；可能晚于原版发行。\n\n" + org.jsoup.Jsoup.parse(intro).text(),
            novelInfo = NovelInfo(synopsis = org.jsoup.Jsoup.parse(intro).text(),
                status = when (data.optString("status")) { "completed" -> tr("已完结"); "ongoing" -> tr("连载中"); else -> null },
                updatedAt = updated.takeIf(String::isNotBlank), volumeCount = volumes.takeIf { it > 0 },
                chapterCount = data.optInt("chapterCount").takeIf { it > 0 },
                wordCount = data.optLong("wordCount").takeIf { it > 0 }?.let { "%,d 字".format(it) },
                publisher = data.optString("publisher").takeIf(String::isNotBlank),
                tags = data.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty(),
                translation = "中文译本 · 文库版", notice = "含插图；译者以书内标注为准，收录可能晚于原版发行。"))
    }
    private suspend fun detail(bookId: String, fresh: Boolean = false, rules: ManagedNativeNovel? = rules()): JSONObject =
        mutex.withLock {
            val key = CacheKey(bookId, rules)
            cache[key]?.takeIf { !fresh && SystemClock.elapsedRealtime() - it.at < 60_000 }?.json
                ?: json(bookUrl(bookId, rules), rules).also { cache.put(key, Cached(SystemClock.elapsedRealtime(), it)) }
        }
    private suspend fun <T> result(action: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(action()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(tr("中文文库连接失败，请稍后重试"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "中文文库数据格式异常")) }
    }
    override suspend fun search(keyword: String) = result {
        if (keyword.isBlank()) return@result emptyList<SearchBook>()
        val rules = rules()
        val url = baseUrl.newBuilder().addPathSegments("api/books").useNativePath(rules, "searchPath")
            .addQueryParameter(rules?.get("searchParam") ?: "q", keyword.trim())
            .addQueryParameter("page", "1").addQueryParameter("limit", "24").build()
        require(url.queryParameterNames.none { url.queryParameterValues(it).size > 1 }) { "Duplicate source search parameter" }
        val items = json(url, rules).optJSONArray(rules?.get("searchListKey") ?: "items") ?: throw SourceException.ParseError(tr("未返回文库书籍列表"))
        (0 until items.length()).mapNotNull { i -> items.optJSONObject(i)?.let { data ->
            book(data, rules).also { cache.put(CacheKey(it.id, rules), Cached(SystemClock.elapsedRealtime(), data)) }
        } }.distinctBy { it.id }
    }
    private val discoveryContext = context.applicationContext
    private val discovery by lazy { Wenku8Discovery(baseUrl,
        java.io.File(discoveryContext.cacheDir, "wenku8-discover-${baseUrl.toString().hashCode()}.json"),
        ::json, { row -> book(row) }, managedJson = { nativeHttp.json(it) },
        fixedMetadataBook = { row, profile -> book(row, profile, discovered = true) }) }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = result { discovery.catalog(rules()?.forOperation("discover")) }
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result { discovery.discover(query, rules()?.forOperation("discover")) }
    override suspend fun getDetail(bookId: String) = result {
        val rules = rules()
        book(detail(bookId, rules = rules), rules)
    }
    override suspend fun refreshNovelDetail(bookId: String) = result {
        val rules = rules()
        book(detail(bookId, fresh = true, rules = rules), rules)
    }
    override suspend fun getDownloadInfo(bookId: String) = result {
        val rules = rules()
        val linkKey = rules?.get("downloadLinkKey")
        // A search result is metadata, not proof that this exact book has an authorized file URL.
        val data = detail(bookId, fresh = linkKey != null, rules = rules)
        val title = book(data, rules).title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (linkKey == null) {
            DownloadInfo(bookUrl(bookId).newBuilder().addPathSegment("download").build().toString(),
                "$title.epub", "epub", referer = baseUrl.toString())
        } else {
            require(data.optLong("id").toString() == bookId) { "Book detail changed identity before EPUB download" }
            val raw = data.opt(linkKey) as? String ?: error("Authorized direct EPUB link is unavailable")
            val link = wenkuManagedEpubLink(baseUrl, bookId, raw)
            DownloadInfo(ManagedPublicTransfer.bookUrl(link, "epub"), "$title.epub", "epub")
        }
    }
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true
}
