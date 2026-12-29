package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import com.example.comments.ChapterCommentSummary
import com.example.comments.CommentHttp
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.commentPageNumber
import com.example.comments.commentResult
import com.example.comments.commentValue
import com.example.comments.count
import com.example.comments.objects
import com.example.comments.requireNumericCommentId
import com.example.comments.stringOrNull
import com.example.data.readImportBytes
import com.example.source.*
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedNativeNovel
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

/** Guest-facing AutoNovel web-novel API, independently adapted from its public API contract. */
class AutoNovelSource internal constructor(
    context: Context,
    private val baseUrl: HttpUrl,
    client: OkHttpClient?,
    private val forumBaseUrl: HttpUrl = "https://forum.novelia.cc/".toHttpUrl(),
) : ComicSource, UpdatableNovelSource {
    constructor(
        context: Context,
        baseUrl: HttpUrl = "https://n.novelia.cc/".toHttpUrl(),
        client: OkHttpClient? = null,
    ) : this(context, baseUrl, client, "https://forum.novelia.cc/".toHttpUrl())

    override val id = "auto_novel"
    override val name = "Novelia"
    override suspend fun getShareUrl(bookId: String): String {
        path(bookId) // Reuse the source's identity validation.
        return baseUrl.newBuilder().addPathSegments("novel/$bookId").build().toString()
    }
    override val capabilities = SourceCapabilities(supportOnlineText = true)
    private val http = client ?: JsSourceProxy.failoverClient(context.applicationContext,
        SharedHttpTransport.builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS).build())
    private val nativeHttp by lazy { ManagedNativeNovelTransport(setOf(baseUrl.host), client) }
    private val forumHttp = CommentHttp(http, name)
    override val supportsNovelComments = true

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = commentResult(name) {
        val page = getBookReviews(bookId, null).commentValue()
        ChapterCommentSummary(id, name, bookId, chapterId, bookReviewCount = page.totalCount ?: 0)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = commentResult(name) {
        val page = commentPageNumber(cursor, name)
        val json = forumPage(bookId, page)
        val total = json.count("total")
        val items = json.getJSONArray("items").objects().mapNotNull { row ->
            val commentId = row.stringOrNull("id") ?: return@mapNotNull null
            val content = row.stringOrNull("content") ?: return@mapNotNull null
            val replyCount = row.count("replyCount")
            NovelCommentItem(
                commentId, row.stringOrNull("authorUsername").orEmpty(), content = content,
                replyCount = replyCount, createdAtText = row.stringOrNull("createdAt"), providerId = id,
                hasReplies = replyCount > 0, canLoadMoreReplies = replyCount > 0,
            )
        }
        val next = (page + 1).toString().takeIf { page * 20L < total && items.isNotEmpty() }
        NovelCommentPage(items, next != null, next, total)
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = commentResult(name) {
        val page = commentPageNumber(cursor, name)
        val json = forumPage(bookId, page, requireNumericCommentId(commentId, name))
        val items = json.getJSONArray("items").objects().mapNotNull { row ->
            val replyId = row.stringOrNull("id") ?: return@mapNotNull null
            val content = row.stringOrNull("content") ?: return@mapNotNull null
            NovelCommentReply(replyId, row.stringOrNull("authorUsername").orEmpty(), content = content,
                createdAtText = row.stringOrNull("createdAt"))
        }
        NovelCommentReplyPage(items, (page + 1).toString().takeIf { page * 20L < json.count("total") && items.isNotEmpty() })
    }

    private suspend fun forumPage(bookId: String, page: Int, rootId: String? = null): JSONObject {
        try {
            path(bookId)
        } catch (_: IllegalArgumentException) {
            throw SourceException.ParseError("无效的小说标识")
        }
        val (provider, novel) = bookId.split('/')
        val url = forumBaseUrl.newBuilder().addPathSegments("api/v1/external/comment/novel")
            .addPathSegment("web-$provider-$novel")
            .apply { if (rootId != null) addPathSegment(rootId).addPathSegment("reply") }
            .addQueryParameter("page", page.toString()).addQueryParameter("page_size", "20").build()
        return forumHttp.json(Request.Builder().url(url).header("Accept", "application/json").build())
    }

    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel(id)
    private val providers = setOf("syosetu", "kakuyomu", "novelup", "hameln", "alphapolis")
    private data class Metadata(val at: Long, val data: JSONObject)
    private data class CacheKey(val id: String, val rules: ManagedNativeNovel?)
    private val metadata = LruCache<CacheKey, Metadata>(16)
    private val metadataMutex = Mutex()
    private val texts = object : LruCache<CacheKey, String>(4 * 1024 * 1024) {
        override fun sizeOf(key: CacheKey, value: String) = value.length * 2
    }
    private val textMutex = Mutex()

    private fun path(bookId: String, rules: ManagedNativeNovel? = null): HttpUrl {
        val parts = bookId.split('/')
        require(parts.size == 2 && parts[0] in providers && parts[1].matches(Regex("[A-Za-z0-9_-]{1,100}"))) {
            "无效的小说标识"
        }
        return baseUrl.newBuilder().addPathSegments("api/novel").useNativePath(rules, "detailPath")
            .addPathSegment(parts[0]).addPathSegment(parts[1]).build()
    }

    private suspend fun json(url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/119.0.0.0 Mobile Safari/537.36")
            .header("Referer", baseUrl.toString()).build()
        return guestNovelIoRetry { http.newCall(request).executeCancellable().use { response ->
            if (response.code == 401) throw SourceException.NetworkError(tr("Novelia 当前未开放免登录访问（HTTP 401），请稍后重试或换源"))
            if (!response.isSuccessful) throw SourceException.NetworkError("轻小说源返回 HTTP ${response.code}")
            SourceResponse.jsonObject(response.readSourceText())
        } }
    }

    private suspend fun json(url: HttpUrl, rules: ManagedNativeNovel?): JSONObject =
        if (rules == null) json(url) else nativeHttp.json(url)

    private suspend fun detail(bookId: String, fresh: Boolean = false, rules: ManagedNativeNovel? = rules()): JSONObject =
        metadataMutex.withLock {
            val key = CacheKey(bookId, rules)
            metadata[key]?.takeIf { !fresh && SystemClock.elapsedRealtime() - it.at < 60_000 }?.data
                ?: json(path(bookId, rules), rules).also { metadata.put(key, Metadata(SystemClock.elapsedRealtime(), it)) }
        }

    private fun title(data: JSONObject, rules: ManagedNativeNovel?, chapter: Boolean = false) =
        (data.opt(rules?.get(if (chapter) "chapterTitleKey" else "titleKey") ?: "titleZh") as? String).orEmpty()
            .ifBlank { (data.opt(rules?.get("originalTitleKey") ?: "titleJp") as? String).orEmpty() }
    private fun book(bookId: String, data: JSONObject, rules: ManagedNativeNovel? = null): SearchBook {
        val author = data.optJSONArray("authors")?.let { authors ->
            (0 until authors.length()).mapNotNull { i ->
                authors.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }
            }.joinToString("、")
        }.orEmpty()
        val toc = data.optJSONArray(rules?.get("catalogListKey") ?: "toc")
        val chapters = toc?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i)?.takeIf { c -> c.optString("chapterId").isNotBlank() } } }
        val updated = data.optLong("updateAt", data.optLong("syncAt", 0))
        val tags = data.optJSONArray("keywords")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
        return SearchBook(bookId, id, title(data, rules), author, format = "epub", language = "中文（机翻）",
            description = tr("日本轻小说 Web 版，正文为中文机器翻译；缺译章节会提示等待译文。\n\n") +
                (data.opt("introductionZh") as? String).orEmpty(),
            novelInfo = NovelInfo(synopsis = (data.opt("introductionZh") as? String),
                originalTitle = (data.opt(rules?.get("originalTitleKey") ?: "titleJp") as? String), status = (data.opt("type") as? String),
                latestChapter = chapters?.lastOrNull()?.let { title(it, rules, chapter = true) },
                chapterCount = chapters?.size ?: data.optInt("jp").takeIf { it > 0 },
                updatedAt = updated.takeIf { it > 0 }?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(it * 1000)) },
                tags = tags, translation = "中文机翻 · 日本 Web 版",
                notice = "机器翻译；整本文件的缺译章节取决于原站译文进度。"))
    }

    private suspend fun <T> result(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        try { SourceResult.Success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: java.io.IOException) { SourceResult.Error(SourceException.NetworkError(tr("轻小说源连接失败，请稍后重试"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.ParseError(e.message ?: "轻小说数据格式异常")) }
    }

    override suspend fun search(keyword: String) = result {
        val rules = rules()
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList<SearchBook>()
        if (query.lowercase().replace(Regex("[ :：-]"), "") in setOf("re0", "rezero")) {
            return@result listOf(book("syosetu/n2267be", detail("syosetu/n2267be", rules = rules), rules))
        }
        val url = baseUrl.newBuilder().addPathSegments("api/novel").useNativePath(rules, "searchPath")
            .addQueryParameter("page", "0").addQueryParameter("pageSize", "20")
            .addQueryParameter(rules?.get("searchParam") ?: "query", query).addQueryParameter("provider", providers.joinToString(","))
            .addQueryParameter("type", "0").addQueryParameter("level", "1")
            .addQueryParameter("translate", "2").addQueryParameter("sort", "0").build()
        require(url.queryParameterNames.none { url.queryParameterValues(it).size > 1 }) { "Duplicate source search parameter" }
        val items = json(url, rules).optJSONArray(rules?.get("searchListKey") ?: "items") ?: throw SourceException.ParseError(tr("未返回小说列表"))
        (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val provider = item.optString("providerId")
            val novel = item.optString("novelId")
            if (provider !in providers || !novel.matches(Regex("[A-Za-z0-9_-]{1,100}")) ||
                title(item, rules).isBlank()) null else book("$provider/$novel", item, rules)
        }.distinctBy { it.id }
    }

    private val discovery by lazy { AutoNovelDiscovery(baseUrl, ::json, { bookId, row -> book(bookId, row) },
        managedJson = { nativeHttp.json(it) }) }
    override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(discovery.catalog)
    override suspend fun discover(query: com.example.discover.DiscoverQuery) = result { discovery.discover(query, rules()?.forOperation("discover")) }

    override suspend fun getDetail(bookId: String) = result {
        val rules = rules()
        book(bookId, detail(bookId, rules = rules), rules)
    }
    override suspend fun refreshNovelDetail(bookId: String) = result {
        val rules = rules()
        book(bookId, detail(bookId, fresh = true, rules = rules), rules)
    }
    override suspend fun getChapters(bookId: String) = result {
        val rules = rules()
        val toc = detail(bookId, rules = rules).optJSONArray(rules?.get("catalogListKey") ?: "toc") ?: throw SourceException.ParseError(tr("未返回完整目录"))
        var group = ""
        (0 until toc.length()).mapNotNull { i ->
            val item = toc.optJSONObject(i) ?: return@mapNotNull null
            val chapterId = item.optString("chapterId")
            if (chapterId.isBlank()) { group = title(item, rules, chapter = true); return@mapNotNull null }
            require(chapterId.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { tr("章节标识无效") }
            ComicChapter("$bookId/$chapterId", title(item, rules, chapter = true), volume = group, order = i.toFloat())
        }.distinctBy { it.id }.also { require(it.isNotEmpty()) { tr("小说目录为空") } }
    }

    override suspend fun getChapterText(chapterId: String) = result {
        val rules = rules()
        val key = CacheKey(chapterId, rules)
        textMutex.withLock {
            texts[key] ?: run {
                val bookId = chapterId.substringBeforeLast('/')
                val chapter = chapterId.substringAfterLast('/')
                require(chapter.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { tr("章节标识无效") }
                val defaultBook = path(bookId, rules)
                val url = rules?.get("chapterPath")?.let {
                    baseUrl.newBuilder().encodedPath(it).addPathSegments(bookId).addPathSegment(chapter).build()
                } ?: defaultBook.newBuilder().addPathSegment("chapter").addPathSegment(chapter).build()
                val data = json(url, rules)
                paragraphText(data, rules?.get("readerKey") ?: "paragraphs").also { texts.put(key, it) }
            }
        }
    }

    internal fun paragraphText(data: JSONObject, originalKey: String = "paragraphs"): String {
        val original = data.optJSONArray(originalKey) ?: throw SourceException.ParseError(tr("正文缺失"))
        val translations = listOf("sakuraParagraphs", "gptParagraphs", "youdaoParagraphs", "baiduParagraphs")
            .mapNotNull { data.optJSONArray(it)?.takeIf { a -> a.length() == original.length() } }
        var missing = 0
        val paragraphs = (0 until original.length()).map { i ->
            val source = (original.opt(i) as? String).orEmpty().trim()
            val text = translations.firstNotNullOfOrNull { (it.opt(i) as? String)?.trim()?.takeIf(String::isNotEmpty) }
                ?: when {
                    source.startsWith("<图片>") || source.none { it.isLetter() } -> source
                    else -> { missing++; "" }
                }
            val normalized = SourceBodyNormalizer.normalizeBlock(text)
            if (normalized.startsWith("<图片>")) "[插图] " + normalized.removePrefix("<图片>") else normalized
        }
        if (missing > 0) throw SourceException.ParseError("本章中文译文尚未齐全（缺 $missing 段），请稍后重试")
        return paragraphs.filter(String::isNotBlank).joinToString("\n\n").also { require(it.isNotBlank()) { tr("本章中文译文为空") } }
    }

    override suspend fun getDownloadInfo(bookId: String) = getDownloadInfo(bookId, "epub")
    override suspend fun getDownloadInfo(bookId: String, preferredFormat: String?) = result {
        val format = preferredFormat?.lowercase()?.takeIf { it in setOf("epub", "txt") } ?: "epub"
        val rules = rules()
        val fileName = title(detail(bookId, rules = rules), rules).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".$format"
        val url = path(bookId).newBuilder().addPathSegment("file")
            .addQueryParameter("mode", "zh").addQueryParameter("translationsMode", "priority")
            .addQueryParameter("type", format).addQueryParameter("filename", fileName)
        listOf("sakura", "gpt", "youdao", "baidu").forEach { url.addQueryParameter("translations", it) }
        DownloadInfo(url.build().toString(), fileName, format, referer = baseUrl.toString())
    }
    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        SourceResult.Error(SourceException.ParseError(tr("请使用小说文字阅读器")))
    override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
    override suspend fun logout() = Unit
    override suspend fun isLoggedIn() = true
}
