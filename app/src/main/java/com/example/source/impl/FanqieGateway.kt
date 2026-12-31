package com.example.source.impl

import com.example.comments.ChapterCommentSummary
import com.example.comments.CommentHttp
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.ParagraphCommentSummary
import com.example.comments.commentResult
import com.example.comments.count
import com.example.comments.flag
import com.example.comments.intOrNull
import com.example.comments.objects
import com.example.comments.stringOrNull
import com.example.i18n.tr

import com.example.source.*
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup

/** Anonymous public catalogues; chapter text is fetched through Fanqie's signed Android reader channel. */
internal class FanqieGateway(private val http: OkHttpClient, testClient: OkHttpClient? = null) {
    private val managedHttp by lazy { ManagedNativeNovelTransport(setOf("novel.snssdk.com", "fanqienovel.com"), testClient) }
    @Volatile private var lastReviewCount: Pair<String, Int>? = null
    private val commentHttp by lazy { CommentHttp(http, "番茄小说评论") }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel("fanqie")
    private val notice = "搜索、目录与正文来自番茄公开接口。接口可能调整或限制部分内容，更新与覆盖以实际返回为准。"
    private companion object {
        /** Illustrations inside chapter bodies are relative paths; resolve them here. */
        const val BASE_URL = "https://fanqienovel.com/"
        const val COMMENT_BASE_URL = "https://api5-normal-sinfonlineb.fqnovel.com/reading/ugc/idea/"
        const val REVIEW_BASE_URL = "https://reading.snssdk.com/reading/ugc/novel_comment/"
        const val COMMENT_UA = "com.dragon.read/72432 (Linux; U; Android 13; zh_CN; Pixel 6; " +
            "Build/TQ3A.230901.001; Cronet/TTNetVersion:b4d74d15 2023-04-20 QuicVersion:0144d358 2023-03-24)"
        const val CHAPTER_COMMENT_PARA_INDEX = 10000
        const val CONTENT_URL = "https://novel.snssdk.com/api/novel/book/reader/content/v1"
        const val CONTENT_UA = "com.ss.android.article.news/13400 (Linux; U; Android 10; zh_CN; tb8788p1_64_bsp; " +
            "Build/QQ3A.200805.001; Cronet/TTNetVersion:fc4cebd3 2024-12-10 QuicVersion:d9628e3d 2024-10-11)"
    }
    private fun id(value: String) = value.also { require(it.matches(Regex("[0-9]{18,20}"))) { tr("番茄小说标识无效") } }

    suspend fun commentSummary(bookId: String, chapterId: String) = commentResult("番茄小说评论") {
        val item = commentChapterId(chapterId)
        val book = id(bookId)
        val url = ugcCommentUrl("list/v/", book, item)
        val data = commentData(
            Request.Builder().url(url)
                .header("User-Agent", COMMENT_UA)
                .header("Accept", "application/json")
                .build(),
        )
        val ideaData = data.optJSONObject("idea_data")
        val rows = data.optJSONArray("paragraph_summaries") ?: data.optJSONArray("para_list")
        val map = data.optJSONObject("data") ?: data.optJSONObject("paragraph_counts")
        val explicitChapterCount = data.intOrNull("chapter_comment_count")
        if (ideaData == null && rows == null && map == null && explicitChapterCount == null) {
            throw SourceException.ParseError("番茄小说评论统计响应格式异常")
        }
        var chapterBucketCount: Int? = null
        val paragraphs = when {
            ideaData != null -> ideaData.keys().asSequence().mapNotNull { key ->
                val idx = key.toIntOrNull() ?: return@mapNotNull null
                val row = ideaData.optJSONObject(key) ?: return@mapNotNull null
                if (idx == CHAPTER_COMMENT_PARA_INDEX) {
                    chapterBucketCount = (row.intOrNull("idea_count") ?: row.intOrNull("comment_count") ?: row.count("count"))
                        .coerceAtLeast(0)
                    return@mapNotNull null
                }
                if (idx !in 0 until CHAPTER_COMMENT_PARA_INDEX) return@mapNotNull null
                paragraphSummary(idx, row, anchorFallback = item)
            }.toList()
            rows != null -> rows.objects().mapNotNull { row ->
                paragraphSummary(row.intOrNull("para_index"), row, anchorFallback = item)
            }
            else -> map?.keys()?.asSequence()?.mapNotNull { key ->
                map.optJSONObject(key)?.let { paragraphSummary(key.toIntOrNull(), it, anchorFallback = item) }
            }?.toList().orEmpty()
        }
        val chapterCount = explicitChapterCount
            ?: chapterBucketCount
            ?: ideaData?.optJSONObject("-1")?.intOrNull("idea_count")
            ?: 0
        ChapterCommentSummary(
            "fanqie", "番茄小说", bookId, chapterId,
            chapterCommentCount = chapterCount.coerceAtLeast(0),
            bookReviewCount = data.intOrNull("comment_cnt") ?: lastReviewCount?.takeIf { it.first == book }?.second ?: 0,
            paragraphSummaries = paragraphs.sortedBy { it.paragraphIndex },
            notice = if (ideaData == null && explicitChapterCount == null) "番茄小说暂未返回章评统计" else null,
        )
    }

    private fun paragraphSummary(index: Int?, row: JSONObject, anchorFallback: String? = null): ParagraphCommentSummary? {
        val count = (row.intOrNull("idea_count") ?: row.intOrNull("comment_count") ?: row.count("count")).coerceAtLeast(0)
        if (index == null || index < 0 || count == 0) return null
        val anchor = row.stringOrNull("group_id") ?: anchorFallback
        return ParagraphCommentSummary(
            index,
            row.stringOrNull("para_src_content") ?: row.stringOrNull("quote_text"),
            count,
            anchor,
            row.stringOrNull("hot_preview"),
        )
    }

    suspend fun paragraphComments(
        bookId: String, chapterId: String, index: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> {
        if (index < 0) return SourceResult.Error(SourceException.ParseError("番茄小说段落索引无效"))
        return commentList(bookId, chapterId, index, cursor, label = "番茄小说段评")
    }

    suspend fun chapterComments(
        bookId: String, chapterId: String, cursor: String?,
    ): SourceResult<NovelCommentPage> =
        commentList(bookId, chapterId, CHAPTER_COMMENT_PARA_INDEX, cursor, label = "番茄小说章评")

    suspend fun bookReviews(bookId: String, cursor: String?) =
        commentList(bookId, null, null, cursor, "番茄小说书评").also { result ->
            result.getOrNull()?.totalCount?.let { lastReviewCount = bookId to it }
        }

    private suspend fun commentList(
        bookId: String, chapterId: String?, paraIndex: Int?, cursor: String?, label: String,
    ) = commentResult(label) {
        val item = chapterId?.let(::commentChapterId)
        val book = id(bookId)
        val offset = if (cursor.isNullOrBlank()) 0 else {
            cursor.toIntOrNull()?.takeIf { it >= 0 } ?: throw SourceException.ParseError("番茄小说评论分页游标无效")
        }
        val url = ugcCommentUrl(
            if (item == null) "book/v/" else "comment_list/v/", book, item,
            buildMap {
                if (paraIndex != null) put("para_index", paraIndex.toString())
                put("count", "20")
                put("offset", offset.toString())
                put("sort", "0")
            },
        )
        val data = commentData(
            Request.Builder().url(url)
                .header("User-Agent", COMMENT_UA)
                .header("Accept", "application/json")
                .build(),
        )
        val rawList = when {
            data.has("comment") -> data.opt("comment")
            data.has("comments") -> data.opt("comments")
            data.has("data_list") -> data.opt("data_list")
            else -> null
        }
        val list = when (rawList) {
            is JSONArray -> rawList
            JSONObject.NULL -> JSONArray()
            else -> throw SourceException.ParseError("番茄小说未返回评论列表")
        }
        val defaultQuote = data.stringOrNull("para_src_content")?.trim()?.takeIf { it.isNotEmpty() }
        val items = list.objects().mapNotNull { commentItem(it, defaultQuote) }
        if (list.length() > 0 && items.isEmpty()) throw SourceException.ParseError("番茄小说评论条目格式异常")
        val info = data.optJSONObject("common_list_info") ?: data
        val hasMore = data.flag("has_more") || info.flag("has_more")
        val nextOffset = data.intOrNull("next_offset")?.takeIf { hasMore && it > offset }?.toString()
        val next = nextOffset ?: info.stringOrNull("cursor")?.takeIf { hasMore && it.isNotEmpty() && it != cursor }
        val total = data.intOrNull("comment_cnt") ?: data.intOrNull("count") ?: info.intOrNull("total_count") ?: info.intOrNull("total")
        NovelCommentPage(items, next != null, next, total)
    }

    private fun commentItem(row: JSONObject, defaultQuote: String? = null): NovelCommentItem? {
        val comment = row.optJSONObject("comment") ?: row
        val common = comment.optJSONObject("common") ?: comment
        val user = common.optJSONObject("user_info")
        val author = user?.optJSONObject("base_info") ?: user
        val stats = comment.optJSONObject("stat") ?: comment
        val id = comment.stringOrNull("comment_id") ?: comment.stringOrNull("id") ?: return null
        val content = common.optJSONObject("content")?.stringOrNull("text")
            ?: common.stringOrNull("text") ?: common.stringOrNull("content") ?: return null
        val replyCount = stats.count("reply_count")
        val hasReply = comment.flag("has_reply") || replyCount > 0
        val createdAt = formatTimestamp(common.opt("create_timestamp"))
            ?: common.stringOrNull("create_time")
        val quoteText = comment.optJSONObject("expand")?.stringOrNull("para_src_content") ?: defaultQuote
        val isAuthor = user?.flag("is_author") == true || user?.optJSONObject("user_tag")?.flag("is_author") == true
        return NovelCommentItem(
            id = id,
            author = author?.stringOrNull("user_name") ?: common.optString("user_name", ""),
            avatarUrl = author?.stringOrNull("user_avatar"),
            content = content,
            quoteText = quoteText,
            likes = stats.count("digg_count"),
            replyCount = replyCount,
            createdAtText = createdAt,
            ratingOutOfTen = comment.intOrNull("score")?.takeIf { it in 1..10 },
            isHot = comment.flag("is_hot"),
            isAuthor = isAuthor,
            providerId = "fanqie",
            hasReplies = hasReply,
        )
    }

    private fun formatTimestamp(raw: Any?): String? {
        val seconds = when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
            else -> null
        } ?: return null
        if (seconds <= 0L) return null
        val millis = if (seconds < 10_000_000_000L) seconds * 1_000L else seconds
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply {
            timeZone = TimeZone.getDefault()
        }.format(Date(millis))
    }

    private fun commentChapterId(chapterId: String): String {
        val url = runCatching { chapterId.toHttpUrl() }.getOrNull()
        val item = if (url == null) chapterId else {
            if (!url.isHttps || url.host != "fanqienovel.com" || url.pathSegments.firstOrNull() != "reader") {
                throw SourceException.ParseError("番茄小说章节标识无效")
            }
            url.pathSegments.last()
        }
        return item.takeIf { it.matches(Regex("[0-9]{18,20}")) }
            ?: throw SourceException.ParseError("番茄小说章节标识无效")
    }

    private fun ugcCommentUrl(
        endpoint: String, bookId: String, itemId: String?, extra: Map<String, String> = emptyMap(),
    ): HttpUrl = (if (itemId == null) REVIEW_BASE_URL else COMMENT_BASE_URL).toHttpUrl().newBuilder()
        .addPathSegments(endpoint)
        .addQueryParameter("aid", "1967")
        .addQueryParameter("app_name", "novelapp")
        .addQueryParameter("device_platform", "android")
        .addQueryParameter("version_code", "72432")
        .addQueryParameter("version_name", "7.2.4.32")
        .addQueryParameter("book_id", bookId)
        .apply {
            if (itemId != null) {
                addQueryParameter("item_id", itemId)
                addQueryParameter("item_version", "0")
            }
            for ((k, v) in extra) addQueryParameter(k, v)
        }
        .build()

    private suspend fun commentData(request: Request): JSONObject {
        val json = commentHttp.json(request)
        val code = json.intOrNull("code") ?: json.intOrNull("status_code") ?: 0
        if (code != 0 && code != 200) throw SourceException.ParseError("番茄小说评论接口暂不可用")
        return json.optJSONObject("data") ?: json
    }

    private suspend fun json(url: HttpUrl): JSONObject = guestNovelIoRetry {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0").header("Referer", "https://${url.host}/").build()
        http.newCall(request).executeCancellable().use { response ->
            require(response.request.url.host == url.host && response.request.url.scheme == "https") { tr("番茄接口跳转地址异常") }
            if (!response.isSuccessful) throw SourceException.NetworkError("番茄接口返回 HTTP ${response.code}")
            val body = response.readSourceText(6 * 1024 * 1024)
            if (body.isBlank()) throw java.io.IOException(tr("番茄接口暂时返回空响应"))
            SourceResponse.jsonObject(body).also {
                // This gateway intermittently returns code -1 before the next public GET succeeds.
                if (it.optInt("code", -1) == -1) throw java.io.IOException(tr("番茄接口暂时无法提供此内容，请稍后重试或换源"))
                val code = it.optInt("code", -1)
                if (code !in setOf(0, 200)) {
                    throw SourceException.NetworkError(tr("番茄接口暂时无法提供此内容，请稍后重试或换源"), java.io.IOException("code=$code"))
                }
            }
        }
    }
    private fun array(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun text(data: JSONObject, vararg names: String): String = names.firstNotNullOfOrNull {
        when (val value = data.opt(it)) {
            is String -> value.takeIf(String::isNotBlank)
            is Number -> value.toString()
            else -> null
        }
    }.orEmpty()
    private fun book(data: JSONObject, index: Boolean = false, rules: ManagedNativeNovel? = null): SearchBook {
        val bookId = id(text(data, if (index) "bookId" else "book_id"))
        val title = Jsoup.parse(text(data, if (index) "bookTitle" else rules?.get("titleKey") ?: "title", "book_name")).text()
        require(title.isNotBlank() && !title.contains("***")) { tr("番茄未返回可用书名，作品可能已下架") }
        val intro = text(data, if (index) "bookIntro" else "abstract")
        val status = if (index) text(data, "bookStatus") else when (text(data, "creation_status")) {
            "0" -> tr("已完结"); "1" -> tr("连载中"); else -> tr("状态未知")
        }
        val category = text(data, if (index) "bookType" else "category").takeIf(String::isNotBlank)
            ?: categoryNameFromInfo(data.optString("category_info"))
        return SearchBook(bookId, "fanqie", title, text(data, if (index) "authorName" else "author"),
            cover = text(data, if (index) "coverImgUrl" else "thumb_url").takeIf(String::isNotBlank),
            format = "epub", language = "中文", description = intro,
            novelInfo = NovelInfo(synopsis = intro, status = status,
                category = category,
                translation = "中文网文", notice = notice))
    }
    /** 张老师详情把分类放在 category_info JSON 字符串里（如 [{"Name":"惊悚游戏",...}]）。 */
    private fun categoryNameFromInfo(raw: String): String? {
        if (raw.isBlank()) return null
        return runCatching {
            JSONArray(raw).optJSONObject(0)?.let { obj ->
                sequenceOf("Name", "name").map { obj.optString(it).trim() }.firstOrNull { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    suspend fun search(keyword: String): List<SearchBook> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        // A shared link or numeric ID can open works omitted from the current search index.
        val direct = Regex("^(?:https://fanqienovel\\.com/page/)?([0-9]{18,20})/?(?:\\?.*)?$").matchEntire(query)
        if (direct != null) return listOf(detail(direct.groupValues[1]))
        val active = rules()
        val rules = active?.forOperation("search", "title")
        val found = linkedMapOf<String, SearchBook>()
        var succeeded = false
        var failure: Exception? = null
        try {
            val url = "https://novel.snssdk.com/api/novel/channel/homepage/search/search/v1/".toHttpUrl().newBuilder()
                .useNativePath(rules, "searchPath")
                .addQueryParameter("device_platform", "android").addQueryParameter("parent_enterfrom", "novel_channel_search.tab.")
                .addQueryParameter("offset", "0").addQueryParameter("aid", "1967").addQueryParameter("q", query).build()
            val envelope = if (active == null) json(url) else managedHttp.json(url)
            require(envelope.optInt("code", -1) in setOf(0, 200)) { "Source search unavailable" }
            val items = envelope.getJSONObject("data").getJSONArray(rules?.get("searchListKey") ?: "ret_data")
            array(items).filter { it.optString("genre") == "0" }.forEach { item ->
                runCatching { book(item, rules = rules) }.getOrNull()?.let { found[it.id] = it }
            }
            succeeded = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = e }
        // Repository profiles are confined to the first-party catalogue; a failure must not
        // transfer the request, results, or user's keyword to an unrelated index.
        if (active != null) {
            if (!succeeded) throw requireNotNull(failure)
            return found.values.toList()
        }
        // An exact official result is already sufficient. An optional, slow index must not mask it.
        val target = normalizedTitle(query)
        fun ordered() = found.values.toList()
        if (target.isNotEmpty() && found.values.any { normalizedTitle(it.title) == target }) return ordered()

        try {
            val url = "https://www.shuhuangdian.com/api/book/search".toHttpUrl().newBuilder()
                .addQueryParameter("keyword", query).addQueryParameter("page", "1").addQueryParameter("pageSize", "20").build()
            val items = if (found.isEmpty()) json(url).getJSONObject("data").getJSONArray("books")
                else withTimeoutOrNull(2_500L) { json(url).getJSONObject("data").getJSONArray("books") }
                    ?: return ordered()
            array(items).filter { it.optString("site") == "番茄" && it.optString("id").startsWith("fq") }.forEach { item ->
                runCatching { book(item, true) }.getOrNull()?.let { found.putIfAbsent(it.id, it) }
            }
            succeeded = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = e }
        if (!succeeded) throw requireNotNull(failure)
        return ordered()
    }

    private fun normalizedTitle(value: String) =
        Normalizer.normalize(value, Normalizer.Form.NFKC).filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)

    private suspend fun officialHtml(url: HttpUrl, active: ManagedNativeNovel?): String =
        if (active != null) {
            managedHttp.html(url).outerHtml()
        } else guestNovelIoRetry {
            val request = Request.Builder().url(url).header("Accept", "text/html")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
                .header("Referer", BASE_URL).build()
            http.newCall(request).executeCancellable().use { response ->
                require(response.request.url.host == url.host && response.request.url.scheme == "https") { tr("番茄接口跳转地址异常") }
                if (!response.isSuccessful) throw SourceException.NetworkError("番茄详情页返回 HTTP ${response.code}")
                response.readNovelHtml(6 * 1024 * 1024)
            }
        }

    private fun pageState(html: String): JSONObject? {
        val marker = "window.__INITIAL_STATE__="
        val markerIndex = html.indexOf(marker)
        if (markerIndex < 0) return null
        return runCatching {
            val value = JSONTokener(html.substring(markerIndex + marker.length)).nextValue()
            (value as? JSONObject)?.optJSONObject("page")
        }.getOrNull()
    }

    private fun officialDetail(bookId: String, page: JSONObject): SearchBook? {
        val title = page.optString("bookName").trim()
        if (title.isBlank() || title.contains("***")) return null
        val author = page.optString("author").trim()
        val intro = page.optString("abstract").trim()
        val cover = text(page, "thumbUrl", "thumbUri")
        val category = runCatching {
            val raw = page.optString("categoryV2")
            if (raw.isNotBlank()) JSONArray(raw).optJSONObject(0)?.optString("Name")?.trim()?.takeIf { it.isNotEmpty() } else null
        }.getOrNull() ?: text(page, "category").takeIf { it.isNotBlank() }
        val status = when (text(page, "creationStatus")) {
            "0" -> tr("已完结"); "1" -> tr("连载中"); else -> tr("状态未知")
        }
        return SearchBook(bookId, "fanqie", title, author, cover = cover.takeIf { it.isNotBlank() },
            format = "epub", language = "中文", description = intro,
            novelInfo = NovelInfo(synopsis = intro, status = status, category = category,
                translation = "中文网文", notice = notice))
    }

    suspend fun detail(bookId: String): SearchBook {
        id(bookId)
        val active = rules()
        val pageUrl = BASE_URL.toHttpUrl().newBuilder().addPathSegment("page").addPathSegment(bookId).build()
        val html = runCatching { officialHtml(pageUrl, active) }.getOrNull()
        val official = html?.let { pageState(it) }?.let { officialDetail(bookId, it) }
        val toc = chapters(bookId, active)
        if (official != null) {
            return official.copy(novelInfo = official.novelInfo?.copy(
                chapterCount = toc.size, latestChapter = toc.lastOrNull()?.title))
        }
        if (active != null) {
            // A synced native profile must stay on the first-party page; never fall through to a third-party index.
            val title = html?.let { Jsoup.parse(it).selectFirst("h1")?.text()?.trim() }.orEmpty()
            require(title.isNotBlank()) { tr("番茄未返回可用书名，作品可能已下架") }
            return SearchBook(bookId, "fanqie", title, "", format = "epub", language = "中文",
                novelInfo = NovelInfo(chapterCount = toc.size, latestChapter = toc.lastOrNull()?.title,
                    translation = "中文网文", notice = notice))
        }
        // 书荒殿详情通常 <1s 且带分类/状态；张老师详情偶发挂起（2026-12 实测数次 40s+），作为兜底。
        val fromIndex = try {
            val url = "https://www.shuhuangdian.com/api/book".toHttpUrl().newBuilder().addQueryParameter("id", "fq$bookId").build()
            val item = json(url).getJSONObject("data").getJSONObject("bookInfo")
            require(item.optString("bookId") == bookId && item.optString("site") == "番茄") { tr("番茄详情归属异常") }
            book(item, true)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        val result = fromIndex ?: run {
            val data = json(api("detail", "book_id", bookId)).getJSONObject("data").getJSONArray("book_infos")
            array(data).firstOrNull { it.optString("book_id") == bookId }?.let { book(it) }
                ?: error(tr("番茄详情接口未返回该作品"))
        }
        return result.copy(novelInfo = result.novelInfo?.copy(chapterCount = toc.size, latestChapter = toc.lastOrNull()?.title))
    }

    private fun api(action: String, parameter: String, value: String) = "https://biek.top/api/fq.php".toHttpUrl()
        .newBuilder().addQueryParameter("action", action).addQueryParameter(parameter, value).build()

    suspend fun chapters(bookId: String): List<ComicChapter> = chapters(bookId, rules())
    private suspend fun chapters(bookId: String, active: ManagedNativeNovel?): List<ComicChapter> {
        val rules = active?.forOperation("catalog", "chapterTitle")
        val url = "https://fanqienovel.com/api/reader/directory/detail".toHttpUrl().newBuilder()
            .useNativePath(rules, "catalogPath").addQueryParameter("bookId", id(bookId)).build()
        // This official endpoint has no code field, unlike the other gateways.
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        val data = if (active != null) managedHttp.json(url).getJSONObject("data") else guestNovelIoRetry { http.newCall(request).executeCancellable().use { r ->
            if (!r.isSuccessful) throw SourceException.NetworkError("番茄目录返回 HTTP ${r.code}")
            SourceResponse.jsonObject(r.readSourceText(6 * 1024 * 1024)).getJSONObject("data")
        } }
        return parseChapters(data, rules)
    }
    internal fun parseChapters(data: JSONObject, rules: ManagedNativeNovel? = null): List<ComicChapter> {
        val expected = data.getJSONArray("allItemIds").let { a -> (0 until a.length()).map { id(a.getString(it)) } }
        val volumes = data.getJSONArray(rules?.get("catalogListKey") ?: "chapterListWithVolume")
        val rows = (0 until volumes.length()).flatMap { array(volumes.getJSONArray(it)) }
        require(expected.size in 1..30_000 && expected.distinct().size == expected.size && rows.map { it.optString("itemId") } == expected) { tr("番茄目录为空、重复或不完整") }
        return rows.mapIndexed { i, item ->
            // isChapterLock marks the web reader's app-only preview, including free chapters.
            // The signed Android reader channel is independent of that web presentation flag.
            require(item.has("needPay") && item.optInt("needPay", -1) == 0 &&
                !item.optBoolean("isPaidPublication") && !item.optBoolean("isPaidStory")) {
                "此书含付费章节，不能免登录完整下载"
            }
            val title = item.optString(rules?.get("chapterTitleKey") ?: "title").trim()
            require(title.isNotBlank()) { tr("番茄章节标题缺失") }
            ComicChapter("https://fanqienovel.com/reader/${id(item.getString("itemId"))}", title,
                volume = item.optString("volume_name"), order = i.toFloat())
        }
    }

    /**
     * Fetch plain chapter HTML through Fanqie's signed Android reader channel
     * (`/api/novel/book/reader/content/v1`, DH key exchange). The endpoint returns the whole
     * chapter for free chapters that the web reader only exposes as a short preview, and its
     * text is plain UTF-8 (no web-reader font substitution).
     */
    private suspend fun contentHtml(itemId: String): String {
        val query = "aid=${FanqieContentProtocol.AID_NEWS}&app_name=novelapp&channel=0&device_platform=android" +
            "&device_type=25053RT47C&item_id=$itemId&os_version=10&support_image=1&version_code=66.9"
        return guestNovelIoRetry {
            val generated = FanqieContentProtocol.generateY()
            val ts = System.currentTimeMillis() / 1000
            val request = Request.Builder().url("$CONTENT_URL?$query")
                .header("User-Agent", CONTENT_UA)
                .header("Accept", "application/json")
                .header("y", generated.header)
                .header("x-ss-req-ticket", (ts * 1000).toString())
                .header("x-khronos", ts.toString())
                .header("x-ladon", FanqieContentProtocol.ladonEncrypt(ts, FanqieContentProtocol.LC_ID, FanqieContentProtocol.AID_NEWS))
                .header("x-argus", FanqieContentProtocol.argusSign(query, ts, FanqieContentProtocol.AID_NEWS,
                    FanqieContentProtocol.LC_ID, "", ""))
                .build()
            http.newCall(request).executeCancellable().use { response ->
                require(response.request.url.host == "novel.snssdk.com" && response.request.url.scheme == "https") {
                    tr("番茄接口跳转地址异常")
                }
                if (!response.isSuccessful) throw SourceException.NetworkError("番茄正文接口返回 HTTP ${response.code}")
                val body = response.readSourceText(4 * 1024 * 1024)
                if (body.isBlank()) throw SourceException.NetworkError(tr("番茄正文接口暂时返回空响应"))
                val payload = SourceResponse.jsonObject(body)
                val code = payload.optInt("code", -1)
                if (code !in setOf(0, 200)) {
                    throw SourceException.NetworkError(tr("番茄正文接口暂时不可用"), java.io.IOException("code=$code"))
                }
                val data = payload.optJSONObject("data") ?: throw SourceException.NetworkError(tr("番茄正文接口暂时无法提供此内容，请稍后重试或换源"))
                val headerContent = response.header("c").orEmpty()
                val encrypted = if (headerContent.isNotEmpty() && headerContent != "1") headerContent
                    else data.optString("content")
                val serverY = response.header("y").orEmpty()
                if (serverY.isEmpty() || encrypted.isEmpty()) {
                    throw SourceException.NetworkError(tr("番茄正文接口暂时无法提供此内容，请稍后重试或换源"))
                }
                val plain = try {
                    FanqieContentProtocol.decryptDh(serverY, encrypted, generated.privateKey)
                } catch (e: IllegalArgumentException) {
                    throw SourceException.ParseError(tr("番茄正文解密失败，未保存不完整正文"))
                } catch (e: IllegalStateException) {
                    throw SourceException.NetworkError(e.message ?: tr("番茄正文接口暂时不可用"), e)
                }
                String(plain, Charsets.UTF_8)
            }
        }
    }

    private suspend fun remoteParts(itemId: String): List<NovelPart> {
        var last: Exception? = null
        for (attempt in 0 until 2) {
            try {
                return parseHtmlBody(contentHtml(itemId))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                last = e
                if (attempt == 0) delay(350)
            }
        }
        throw last ?: SourceException.NetworkError(tr("番茄正文接口暂时不可用"))
    }

    suspend fun parts(chapterUrl: String): List<NovelPart> {
        val url = chapterUrl.toHttpUrl()
        require(url.scheme == "https" && url.host == "fanqienovel.com" && url.username.isEmpty() && url.password.isEmpty() &&
            Regex("^/reader/[0-9]{18,20}$").matches(url.encodedPath) && url.port == 443 &&
            url.query == null && url.fragment == null) { "番茄章节地址无效" }
        return remoteParts(id(url.pathSegments.last()))
    }

    /** Legacy JSON gateway body parser, retained for fixtures and saved compatibility. */
    internal fun parseParts(data: JSONObject): List<NovelPart> {
        val nested = data.optJSONObject("data")
        val code = data.optInt("code", nested?.optInt("code", 0) ?: 0)
        if (code !in setOf(0, 200)) {
            throw SourceException.NetworkError(tr("番茄正文接口暂时不可用"), java.io.IOException("code=$code"))
        }
        val payload = nested?.takeIf { it.has("content") } ?: data
        val html = when (val raw = payload.opt("content")) {
            is String -> raw
            is JSONObject -> raw.optString("content")
            null -> ""
            else -> ""
        }.ifBlank { payload.optString("txt", "") }
        if (html.isBlank()) {
            // Missing body is an upstream failure, not an unsupported format: let the caller's
            // bounded retry policy handle it with the gateway's own message when it has one.
            val message = listOf("message", "msg", "error").firstNotNullOfOrNull {
                (payload.opt(it) ?: data.opt(it)) as? String
            }?.takeIf { it.isNotBlank() && !it.contains("失败") } ?: tr("番茄正文接口暂时无法提供此内容，请稍后重试或换源")
            throw SourceException.NetworkError(message)
        }
        return parseHtmlBody(html)
    }

    /**
     * Parse chapter HTML (either the signed reader channel or the legacy JSON gateway) into
     * validated text and illustration parts. Web-reader font-obfuscated bodies are rejected
     * instead of shipping garbled text.
     */
    internal fun parseHtmlBody(html: String): List<NovelPart> {
        // Some gateway builds HTML-escape the body once more (`&lt;p&gt;正文&lt;/p&gt;`). Detect it
        // instead of shipping a chapter whose text is literal markup.
        val decoded = SourceBodyNormalizer.decodeBodyEntities(html)
        // 张老师网关返回的番茄插图仍是未替换的模板（src="{{image_domain}}{...}"）；原样解析会被
        // 补成站内假图并当作真插图去下载，整本下载会在抓图时 404 失败。占位图无法还原签名地址，直接丢弃。
        val withoutPlaceholders = PLACEHOLDER_IMAGE.replace(decoded, "")
        // A base URI is required: every illustration is resolved against it, and a bare
        // parseBodyFragment() would make absUrl() return "" for otherwise valid URLs.
        val doc = Jsoup.parseBodyFragment(withoutPlaceholders, BASE_URL)
        // The signed reader channel wraps the body in header/title and footer chrome.
        doc.select("header, footer").remove()
        // Presentation-only nodes never carry chapter text; canvas/svg/video/audio are font
        // obfuscation or media this reader cannot render offline, so they stay explicit failures.
        doc.select("script, style, noscript, ins, iframe, canvas, svg, video, audio").remove()
        cleanNovelMarkup(doc.body())
        doc.select("img").forEach { img ->
            val resolved = listOf("data-original", "data-src", "src").firstNotNullOfOrNull { attribute ->
                val raw = img.attr(attribute).trim()
                if (raw.contains("{{") || raw.contains("}}")) return@firstNotNullOfOrNull null
                img.absUrl(attribute).takeIf { it.startsWith("https://") || it.startsWith("http://") }
            }
            // A lazy-load placeholder, tracking pixel or data: URI is not an illustration; drop it
            // rather than failing a chapter that still has readable text.
            if (resolved == null) img.remove()
            else {
                img.removeAttr("data-original"); img.removeAttr("data-src")
                img.attr("src", resolved.replaceFirst("http://", "https://"))
            }
        }
        // Empty wrappers and spacer paragraphs carry no text and would otherwise become blank
        // lines in the EPUB.
        doc.select("p").filter { it.text().isBlank() && it.select("img").isEmpty() }.forEach { it.remove() }
        val legit = Regex("https?://[^\\s\"'<>]{4,}")
        val parts = extractParts(doc.body()).mapNotNull { part ->
            when (part) {
                is NovelPart.Image -> part.takeIf { legit.matches(it.url) }
                is NovelPart.Text -> part.takeIf { it.value.isNotBlank() }
            }
        }
        if (parts.isEmpty()) {
            // A body that survives cleanup with nothing usable is usually an interstitial page.
            val text = doc.text()
            throw SourceException.ParseError(
                if (looksLikeGate(text)) tr("番茄章节暂时需要登录或购买，未保存不完整正文")
                else tr("番茄章节为空、缺失或未完整公开，未保存不完整正文"))
        }
        validateParts(parts)
        val text = parts.filterIsInstance<NovelPart.Text>().joinToString("\n") { it.value }
        require(!hasMissingNovelContent(text) && listOf("获取内容失败", "请登录后阅读", "本章未完", "购买本章").none(text::contains)) {
            tr("番茄章节为空、缺失或未完整公开，未保存不完整正文")
        }
        return parts
    }

    private fun looksLikeGate(text: String): Boolean = listOf(
        "请登录后阅读", "登录后阅读", "购买本章", "订阅本章", "本章未公开", "章节不存在", "内容不存在", "404"
    ).any(text::contains)
}

private val PLACEHOLDER_IMAGE = Regex("""<img\b[^>]*\{\{\s*image_domain\s*\}\}[^>]*>""", RegexOption.IGNORE_CASE)
