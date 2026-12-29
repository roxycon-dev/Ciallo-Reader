package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class WeReadCommentProvider internal constructor(
    private val readKey: suspend () -> String?,
    client: OkHttpClient,
    private val endpoint: HttpUrl,
    private val webHost: HttpUrl = "https://weread.qq.com/".toHttpUrl(),
    minimumIntervalMs: Long = 400,
    private val readCookies: suspend () -> String? = { null },
    private val dataCache: CommentCacheStore? = null,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor(secretStore: CommentSecretStore) : this(secretStore, null)

    internal constructor(secretStore: CommentSecretStore, dataCache: CommentCacheStore?) : this(
        secretStore::readWeReadApiKey,
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://i.weread.qq.com/api/agent/gateway".toHttpUrl(),
        "https://weread.qq.com/".toHttpUrl(),
        readCookies = { secretStore.readCookies("weread") }, dataCache = dataCache,
    )

    override val id = "weread"
    override val name = "微信读书"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val publicDetailTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val webSessionTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val reviewCountLock = Mutex()
    private val reviewCounts = LinkedHashMap<String, Pair<Long, Int>>(16, 0.75f, true)
    private val publicDetailLock = Mutex()
    private val publicDetails = LinkedHashMap<String, Pair<Long, PublicBookSnapshot>>(16, 0.75f, true)
    private val publicMarks = LinkedHashMap<String, Pair<Long, JSONObject>>(16, 0.75f, true)
    private val reviewRevision = AtomicLong(0)
    private var countsRevision = 0L

    private data class PublicHighlight(
        val chapterId: String?, val paragraph: ParagraphCommentSummary, val item: NovelCommentItem,
    )

    private data class PublicBookSnapshot(
        val chapters: List<CommentRemoteChapter>,
        val highlightsByChapter: Map<String, List<PublicHighlight>>,
        val allHighlights: List<PublicHighlight>,
        val reviews: List<NovelCommentItem>,
        val totalReviews: Int,
    )

    internal suspend fun isConfigured(): Boolean = !readKey().isNullOrBlank()
    internal suspend fun isWebLoggedIn(): Boolean = !readCookies().isNullOrBlank()

    internal suspend fun invalidateCaches() {
        transport.credentialsChanged()
        webSessionTransport.credentialsChanged()
        val current = reviewRevision.incrementAndGet()
        reviewCountLock.withLock {
            reviewCounts.clear()
            countsRevision = current
        }
    }

    internal suspend fun invalidateReviewCount(bookId: String) {
        val rawBookId = rawBookId(bookId)
        reviewCountLock.withLock {
            reviewCounts.remove(rawBookId)
            reviewCounts.remove(bookId)
        }
    }

    suspend fun validateKey(apiKey: String): SourceResult<Boolean> = commentResult("微信读书授权验证") {
        val response = gateway("/_list", key = apiKey.trim())
        if (response.length() == 0) throw SourceException.ParseError("微信读书授权验证返回空响应")
        true
    }

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("微信读书搜索") {
            val query = keyword.trim().take(150)
            if (query.isEmpty()) return@commentResult emptyList()
            val key = readKey()?.takeIf { it.isNotBlank() }
            if (key != null) {
                val json = gateway("/store/search", JSONObject().put("keyword", query)
                    .put("scope", 0).put("context", "搜索小说《$query》"), key)
                parseStoreSearchBooks(json)
            } else {
                searchPublicWeb(query)
            }
        }

    private suspend fun searchPublicWeb(query: String): List<CommentRemoteBook> {
        val storeUrl = webHost.newBuilder().addPathSegments("api/store/search")
            .addQueryParameter("keyword", query).addQueryParameter("scope", "0").addQueryParameter("count", "12").build()
        val storeBooks = runCatching {
            parseStoreSearchBooks(transport.json(webRequest(storeUrl)))
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            emptyList()
        }
        if (storeBooks.isNotEmpty()) return storeBooks
        val globalUrl = webHost.newBuilder().addPathSegments("web/search/global")
            .addQueryParameter("keyword", query).addQueryParameter("maxIdx", "0")
            .addQueryParameter("fragmentSize", "120").addQueryParameter("count", "12").build()
        val globalJson = transport.json(webRequest(globalUrl))
        return globalJson.optJSONArray("books")?.objects().orEmpty().mapNotNull { row ->
            toRemoteBook(row.optJSONObject("bookInfo") ?: return@mapNotNull null)
        }.distinctBy { rawBookId(it.bookId) }
    }

    private fun parseStoreSearchBooks(json: JSONObject): List<CommentRemoteBook> =
        json.optJSONArray("results")?.objects().orEmpty()
            .filter { it.optInt("scope", 0) in BOOK_SCOPES }
            .sortedBy { it.optInt("scope", 0) == 3 }
            .flatMap { it.optJSONArray("books")?.objects().orEmpty() }
            .mapNotNull { result -> toRemoteBook(result.optJSONObject("bookInfo") ?: return@mapNotNull null) }
            .distinctBy { rawBookId(it.bookId) }

    private fun toRemoteBook(book: JSONObject): CommentRemoteBook? {
        val bookId = book.stringOrNull("bookId") ?: return null
        val title = book.stringOrNull("title") ?: return null
        val vToken = extractDetailToken(book.stringOrNull("deepLink"))
        val encodedId = if (vToken != null) "$bookId|$vToken" else bookId
        return CommentRemoteBook(
            id, name, encodedId, title, book.optString("author", ""),
            book.stringOrNull("cover"), book.optString("intro", ""),
        )
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("微信读书目录") {
            val key = readKey()?.takeIf { it.isNotBlank() }
            if (key != null) {
                gateway("/book/chapterinfo", bookParams(rawBookId(bookId)), key).getJSONArray("chapters").objects()
                    .mapIndexedNotNull { index, chapter ->
                        val uid = chapter.stringOrNull("chapterUid")?.toIntOrNull()?.takeIf { it > 0 }
                            ?: return@mapIndexedNotNull null
                        val title = chapter.stringOrNull("title") ?: return@mapIndexedNotNull null
                        CommentRemoteChapter(uid.toString(), title, chapter.optInt("chapterIdx", index))
                    }
            } else {
                val cookies = readCookies()?.takeIf { it.isNotBlank() }
                if (cookies != null) {
                    val chapters = commentResult("微信读书目录") { webChapters(rawBookId(bookId), cookies) }.getOrNull()
                    if (!chapters.isNullOrEmpty()) return@commentResult chapters
                }
                val snapshot = loadPublicBookSnapshot(bookId)
                // Always provide a universal book-level chapter anchor so local books align even without a full TOC.
                listOf(CommentRemoteChapter(PUBLIC_CHAPTER_ID, "全书热门划线与书评", 0)) + snapshot.chapters
            }
        }

    suspend fun getBookHighlightsAndReviews(
        bookId: String, chapterTitle: String, chapterIndex: Int,
    ): SourceResult<ChapterCommentSummary> = commentResult("微信读书评论") {
        val chapters = getChapters(bookId).commentValue()
        val publicAnchor = chapters.firstOrNull()?.takeIf { it.chapterId == PUBLIC_CHAPTER_ID }
        val numbered = if (publicAnchor == null) chapters else chapters.drop(1)
        val chapter = CommentMatcher.alignChapter(chapterIndex, chapterTitle, numbered, allowPositionFallback = publicAnchor == null)
            ?: publicAnchor
            ?: chapters.firstOrNull()
            ?: throw SourceException.ParseError("微信读书目录中未匹配到这一章")
        getChapterCommentSummary(bookId, chapter.chapterId).commentValue()
    }

    override suspend fun getChapterCommentSummary(
        bookId: String, chapterId: String,
    ): SourceResult<ChapterCommentSummary> = commentResult("微信读书评论") {
        val key = readKey()?.takeIf { it.isNotBlank() }
        if (key == null || chapterId == PUBLIC_CHAPTER_ID) {
            val cookies = if (key == null) readCookies()?.takeIf { it.isNotBlank() } else null
            if (cookies != null) {
                val result = commentResult("微信读书想法") { webSummary(bookId, chapterId, cookies) }
                result.getOrNull()?.let { return@commentResult it }
                return@commentResult guestFallback(bookId, chapterId, result)
            }
            return@commentResult publicSummary(bookId, chapterId, loadPublicBookSnapshot(bookId))
        }
        val chapterUid = chapterId.toIntOrNull()?.takeIf { it > 0 }
            ?: throw SourceException.ParseError("微信读书章节 ID 无效")
        val rawId = rawBookId(bookId)
        val revision = reviewRevision.get()
        var notice: String? = null
        val marks = try {
            gateway("/book/bestbookmarks", bookParams(rawId).put("chapterUid", chapterUid), key)
        } catch (e: CancellationException) {
            throw e
        } catch (_: org.json.JSONException) {
            notice = "微信读书热门划线响应格式异常"
            null
        } catch (e: SourceException) {
            if (SourceResult.Error(e).isCredentialError()) {
                return@commentResult guestFallback(bookId, chapterId, SourceResult.Error(e))
            }
            notice = e.message
            null
        }
        val reviewCount = when (val result = reviewCount(rawId, key, revision)) {
            is SourceResult.Success -> result.data
            is SourceResult.Error -> {
                if (result.isCredentialError()) return@commentResult guestFallback(bookId, chapterId, result)
                if (notice != null) throw result.exception
                notice = result.exception.message
                null
            }
        }
        val summary = publicSummary(bookId, chapterId, loggedInSnapshot(bookId, chapterId, marks, null, fetchGuestIfEmpty = false))
        summary.copy(bookReviewCount = reviewCount ?: summary.bookReviewCount, notice = notice)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> {
        val key = readKey()?.takeIf { it.isNotBlank() }
        if (key == null) {
            return commentResult("微信读书书评") {
                val cookies = readCookies()?.takeIf { it.isNotBlank() }
                if (cookies != null) {
                    val page = commentResult("微信读书书评") { webBookReviews(rawBookId(bookId), cursor, cookies) }
                    page.getOrNull()?.let { return@commentResult it }
                }
                if (cursor != null) return@commentResult NovelCommentPage(emptyList())
                val snapshot = loadPublicBookSnapshot(bookId)
                NovelCommentPage(snapshot.reviews, hasMore = false, nextCursor = null, totalCount = snapshot.totalReviews)
            }
        }
        return bookReviews(rawBookId(bookId), cursor, key)
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("微信读书回复") {
        val cookies = readCookies()?.takeIf { it.isNotBlank() }
        if (cookies == null || cursor != null) return@commentResult NovelCommentReplyPage(emptyList())
        val rawId = rawBookId(bookId)
        val url = webHost.newBuilder().addPathSegments("web/review/single")
            .addQueryParameter("reviewId", commentId).addQueryParameter("commentsCount", "20")
            .addQueryParameter("synckey", "0").build()
        val json = webJson(url, rawId, cookies)
        val rows = json.optJSONArray("comments") ?: json.optJSONObject("review")?.optJSONArray("comments")
        val replies = rows?.objects().orEmpty().mapNotNull { row ->
            val comment = row.optJSONObject("comment") ?: row
            val replyId = comment.stringOrNull("commentId") ?: return@mapNotNull null
            val content = comment.stringOrNull("content") ?: return@mapNotNull null
            val replyAuthor = comment.optJSONObject("replyAuthor") ?: row.optJSONObject("replyAuthor")
            NovelCommentReply(replyId, comment.optJSONObject("author")?.stringOrNull("name").orEmpty(),
                replyAuthor?.stringOrNull("name"), content, comment.count("likesCount"), reviewDate(comment))
        }.distinctBy { it.id }
        NovelCommentReplyPage(replies)
    }

    private suspend fun webChapters(bookId: String, cookies: String): List<CommentRemoteChapter> {
        val url = webHost.newBuilder().addPathSegments("web/book/chapterInfos").build()
        val body = JSONObject().put("bookIds", JSONArray(listOf(bookId)))
        val json = webJson(url, bookId, cookies, body)
        val updated = json.optJSONArray("data")?.optJSONObject(0)?.optJSONArray("updated")
            ?: json.optJSONArray("updated")
        return parseChapters(updated?.objects().orEmpty())
    }

    private suspend fun webSummary(bookId: String, chapterId: String, cookies: String): ChapterCommentSummary {
        val rawId = rawBookId(bookId)
        val revision = reviewRevision.get()
        val chapterUid = chapterId.toIntOrNull()?.takeIf { it > 0 }
        val marks = commentResult("微信读书热门划线") {
            val url = bookmarksUrl(rawId).apply {
                if (chapterUid != null) addQueryParameter("chapterUid", chapterUid.toString())
            }.build()
            webJson(url, rawId, cookies).getJSONObject("bestBookMarks")
        }
        if (marks is SourceResult.Error && marks.exception is SourceException.LoginError) throw marks.exception

        val thoughts = if (chapterUid == null) emptyList() else {
            val result = commentResult("微信读书想法") { webThoughts(rawId, chapterUid, cookies) }
            if (result is SourceResult.Error && result.exception is SourceException.LoginError) throw result.exception
            result.getOrNull().orEmpty()
        }
        val snapshot = if (marks is SourceResult.Success) {
            loggedInSnapshot(bookId, chapterId, marks.data, publicDetail(bookId)?.getOrNull())
        } else {
            val public = commentResult("微信读书热门划线") { loadPublicBookSnapshot(bookId) }
            public.getOrNull() ?: if (thoughts.isNotEmpty()) parsePublicSnapshot(null, null) else public.commentValue()
        }
        val quoted = thoughts.filter { it.quoteText != null }
        val summary = publicSummary(bookId, chapterId, snapshot)
        val reviewCount = if (summary.bookReviewCount > 0) summary.bookReviewCount else {
            cachedReviewCount(rawId, revision) {
                commentResult("微信读书书评") { webBookReviews(rawId, null, cookies) }
            }.let { result ->
                if (result.isCredentialError()) result.commentValue()
                result.getOrNull() ?: 0
            }
        }
        return summary.copy(
            paragraphSummaries = quoted.map { ParagraphCommentSummary(null, it.quoteText, 1, it.id) } +
                summary.paragraphSummaries,
            quotedComments = quoted,
            bookReviewCount = reviewCount,
        )
    }

    private suspend fun webThoughts(bookId: String, chapterUid: Int, cookies: String): List<NovelCommentItem> {
        fun listUrl(listType: Int) = webHost.newBuilder().addPathSegments("web/review/list")
            .addQueryParameter("bookId", bookId).addQueryParameter("listType", listType.toString())
            .addQueryParameter("maxIdx", "0").addQueryParameter("count", "40").addQueryParameter("synckey", "0")
        val primaryUrl = listUrl(8).addQueryParameter("chapterUid", chapterUid.toString()).build()
        val primary = webJson(primaryUrl, bookId, cookies).optJSONArray("reviews")?.objects().orEmpty()
        val rows = primary.ifEmpty {
            val fallback = listUrl(4).addQueryParameter("mine", "0").addQueryParameter("listMode", "2").build()
            webJson(fallback, bookId, cookies).optJSONArray("reviews")?.objects().orEmpty().filter { row ->
                val wrapper = row.optJSONObject("review") ?: row
                val inner = wrapper.optJSONObject("review") ?: wrapper
                val uid = inner.intOrNull("chapterUid") ?: wrapper.intOrNull("chapterUid") ?: row.intOrNull("chapterUid")
                uid == chapterUid || (uid == null && reviewQuote(inner) != null)
            }
        }
        return rows.mapNotNull { review(it, web = true) }.distinctBy { it.id }.take(40)
    }

    private suspend fun webBookReviews(bookId: String, cursor: String?, cookies: String): NovelCommentPage {
        val position = cursor?.split(':', limit = 2)
        val offset = if (cursor == null) 0 else position?.firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw SourceException.ParseError("微信读书书评分页游标无效")
        val syncKey = position?.getOrNull(1)?.toLongOrNull() ?: 0L
        val url = webHost.newBuilder().addPathSegments("web/review/list/best").addQueryParameter("bookId", bookId)
            .addQueryParameter("count", "20").addQueryParameter("maxIdx", offset.toString())
            .addQueryParameter("synckey", syncKey.toString()).build()
        val json = webJson(url, bookId, cookies)
        val rows = json.getJSONArray("reviews").objects()
        val reviews = rows.mapNotNull { review(it, web = true) }.distinctBy { it.id }
        val next = (json.intOrNull("maxIdx") ?: rows.lastOrNull()?.intOrNull("idx"))?.takeIf { it > offset }
        val more = json.flag("reviewsHasMore") || json.flag("hasMore")
        val nextCursor = next?.takeIf { more && reviews.isNotEmpty() }?.let { "$it:${json.optLong("synckey")}" }
        return NovelCommentPage(reviews, nextCursor != null, nextCursor, json.intOrNull("reviewsCnt") ?: reviews.size)
    }

    private suspend fun webJson(url: HttpUrl, bookId: String, cookies: String, body: JSONObject? = null): JSONObject {
        val request = webRequest(url).newBuilder().header("Cookie", cookies)
            .header("Origin", webHost.resolve("/").toString().trimEnd('/'))
            .header("Referer", webHost.newBuilder().addPathSegments("web/reader").addPathSegment(bookId).build().toString())
            .header("Accept", "application/json").apply {
                if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
            }.build()
        val json = webSessionTransport.json(request)
        val code = json.intOrNull("errcode")
        if (code in STALE_CODES) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, "请重新登录微信读书")
        }
        if (code != null && code != 0) throw SourceException.ParseError("微信读书暂时不可用")
        return json.optJSONObject("data") ?: json
    }

    private suspend fun guestFallback(
        bookId: String, chapterId: String, failure: SourceResult<*>,
    ): ChapterCommentSummary {
        val stale = failure.isCredentialError()
        val snapshot = commentResult(name) { loadPublicBookSnapshot(bookId) }
        if (snapshot is SourceResult.Error && stale && failure is SourceResult.Error) throw failure.exception
        return publicSummary(bookId, chapterId, snapshot.commentValue()).copy(sessionStale = stale)
    }

    private suspend fun loggedInSnapshot(
        bookId: String, chapterId: String, marks: JSONObject?, detail: JSONObject?, fetchGuestIfEmpty: Boolean = true,
    ): PublicBookSnapshot {
        val rows = marks?.optJSONArray("items")?.objects().orEmpty()
        val filtered = rows.isNotEmpty() && rows.all { it.stringOrNull("chapterUid") == chapterId }
        val loggedIn = parsePublicSnapshot(marks, detail)
        val public = if (rows.isEmpty() && fetchGuestIfEmpty && loggedIn.allHighlights.isEmpty()) {
            commentResult(name) { loadPublicBookSnapshot(bookId) }.getOrNull()
        } else {
            publicDetailLock.withLock { publicDetails[bookId]?.takeIf { clock() < it.first }?.second }
        } ?: return loggedIn
        val highlights = ((if (filtered) loggedIn.highlightsByChapter[chapterId].orEmpty() else loggedIn.allHighlights) +
            public.allHighlights + loggedIn.allHighlights).distinctBy { it.item.id }
        return loggedIn.copy(
            chapters = (loggedIn.chapters + public.chapters).distinctBy { it.chapterId },
            highlightsByChapter = highlights.filter { it.chapterId != null }.groupBy { checkNotNull(it.chapterId) },
            allHighlights = highlights,
            reviews = loggedIn.reviews.ifEmpty { public.reviews },
            totalReviews = maxOf(loggedIn.totalReviews, public.totalReviews),
        )
    }

    private fun publicSummary(bookId: String, chapterId: String, snapshot: PublicBookSnapshot): ChapterCommentSummary {
        val aligned = snapshot.highlightsByChapter[chapterId].orEmpty()
        val chapterOrder = snapshot.chapters.associate { it.chapterId to it.order }
        val order = chapterOrder[chapterId]
        val nearby = if (order == null) emptyList() else snapshot.allHighlights.filter { highlight ->
            highlight.chapterId != chapterId &&
                chapterOrder[highlight.chapterId]?.let { kotlin.math.abs(it.toLong() - order) <= 3 } == true
        }
        val local = (aligned + nearby).distinctBy { it.item.id }
        val localIds = local.mapTo(HashSet()) { it.item.id }
        val rest = snapshot.allHighlights.filter { it.item.id !in localIds }
        return ChapterCommentSummary(id, name, bookId, chapterId.ifBlank { PUBLIC_CHAPTER_ID },
            paragraphSummaries = local.map { it.paragraph } + rest.map { it.paragraph.copy(exactQuoteOnly = true) },
            highlights = (local + rest).map { it.item }, bookReviewCount = snapshot.totalReviews)
    }

    private suspend fun loadPublicBookSnapshot(bookId: String): PublicBookSnapshot = publicDetailLock.withLock {
        publicDetails[bookId]?.takeIf { clock() < it.first }?.let { return@withLock it.second }
        val raw = rawBookId(bookId)
        val key = JSONArray(listOf("bookmarks", "weread-public", raw)).toString()
        val cached = publicMarks[raw]?.takeIf { clock() < it.first }
            ?: dataCache?.getProviderDataWithTtl(key)?.let { (remaining, marks) -> (clock() + remaining) to marks }
        val bookmarks = cached?.let { SourceResult.Success(it.second) } ?: commentResult("微信读书热门划线") {
            transport.json(webRequest(bookmarksUrl(raw).build())).getJSONObject("bestBookMarks")
        }
        val detail = publicDetail(bookId)
        if (bookmarks is SourceResult.Error && detail !is SourceResult.Success) throw bookmarks.exception
        val marks = bookmarks.getOrNull() ?: JSONObject()
        val expiresAt = cached?.first ?: clock() + PUBLIC_TTL_MS
        if (cached == null) {
            dataCache?.putProviderData(key, marks, PUBLIC_TTL_MS)
        }
        publicMarks[raw] = expiresAt to marks
        if (publicMarks.size > 24) publicMarks.remove(publicMarks.keys.first())
        val snapshot = parsePublicSnapshot(marks, detail?.getOrNull())
        publicDetails[bookId] = expiresAt to snapshot
        if (publicDetails.size > 24) publicDetails.remove(publicDetails.keys.first())
        snapshot
    }

    private fun bookmarksUrl(bookId: String) = webHost.newBuilder().addPathSegments("web/book/bestbookmarks")
        .addQueryParameter("bookId", bookId).addQueryParameter("maxIdx", "0").addQueryParameter("count", "100")

    private suspend fun publicDetail(bookId: String): SourceResult<JSONObject>? =
        detailToken(bookId)?.let { token ->
            commentResult("微信读书书评") {
                val url = webHost.newBuilder().addPathSegment("book-detail")
                    .addQueryParameter("type", "1").addQueryParameter("v", token).build()
                val html = publicDetailTransport.html(webRequest(url), Charsets.UTF_8)
                WeReadNuxtParser.parseState(html)?.optJSONArray("data")?.optJSONObject(0)
                    ?: throw SourceException.ParseError("微信读书公开页面缺少书籍数据")
            }
        }
    private fun parsePublicSnapshot(bookmarks: JSONObject?, detail: JSONObject?): PublicBookSnapshot {
        val fallback = detail?.optJSONObject("bestBookMarks")
        val chapterRows = bookmarks?.optJSONArray("chapters")?.objects().orEmpty() +
            fallback?.optJSONArray("chapters")?.objects().orEmpty()
        val chapters = parseChapters(chapterRows)
        fun parseHighlights(data: JSONObject?) = data?.optJSONArray("items")?.objects().orEmpty().mapNotNull { row ->
            val quote = row.stringOrNull("markText") ?: return@mapNotNull null
            val chapterId = row.intOrNull("chapterUid")?.takeIf { it > 0 }?.toString()
            val bookmarkId = row.stringOrNull("bookmarkId") ?: row.stringOrNull("range")?.let { "$chapterId:$it" }
                ?: return@mapNotNull null
            val count = row.count("totalCount")
            val avatars = row.optJSONArray("users")?.objects().orEmpty()
                .mapNotNull { it.stringOrNull("avatar") }.distinct().take(5)
            PublicHighlight(chapterId, ParagraphCommentSummary(null, quote, count, bookmarkId,
                quotes = listOf(QuoteHeat(quote, count, avatars))),
                NovelCommentItem(bookmarkId, "", content = quote, quoteText = quote, likes = count, isHot = true,
                    providerId = id, highlightAvatars = avatars))
        }.distinctBy { it.item.id }.take(100)
        val highlights = (parseHighlights(bookmarks) + parseHighlights(fallback)).distinctBy { it.item.id }

        val rd = detail?.optJSONObject("reviewData")
        val reviews = rd?.optJSONArray("reviews")?.objects().orEmpty().mapNotNull { review(it) }.distinctBy { it.id }
        val totalReviews = rd?.intOrNull("reviewsCnt")?.coerceAtLeast(reviews.size) ?: reviews.size
        return PublicBookSnapshot(
            chapters = chapters,
            highlightsByChapter = highlights.mapNotNull { highlight -> highlight.chapterId?.let { it to highlight } }
                .groupBy({ it.first }, { it.second }),
            allHighlights = highlights,
            reviews = reviews,
            totalReviews = totalReviews,
        )
    }

    private fun parseChapters(rows: List<JSONObject>): List<CommentRemoteChapter> = rows.mapIndexedNotNull { idx, row ->
        val uid = row.intOrNull("chapterUid")?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
        val title = row.stringOrNull("title") ?: return@mapIndexedNotNull null
        CommentRemoteChapter(uid.toString(), title, row.optInt("chapterIdx", idx + 1))
    }.distinctBy { it.chapterId }

    private suspend fun reviewCount(bookId: String, key: String, revision: Long): SourceResult<Int?> =
        cachedReviewCount(bookId, revision) { bookReviews(bookId, null, key) }

    private suspend fun cachedReviewCount(
        bookId: String, revision: Long, fetch: suspend () -> SourceResult<NovelCommentPage>,
    ): SourceResult<Int?> = reviewCountLock.withLock {
        val current = reviewRevision.get()
        if (countsRevision != current) {
            reviewCounts.clear()
            countsRevision = current
        }
        if (revision != current) return@withLock fetch().map { it.totalCount }
        val cached = reviewCounts[bookId]
        if (cached != null && clock() < cached.first) return@withLock SourceResult.Success(cached.second)
        fetch().map { page ->
            page.totalCount?.also { count ->
                reviewCounts[bookId] = (clock() + 15 * 60_000L) to count
                if (reviewCounts.size > 48) reviewCounts.remove(reviewCounts.keys.first())
            }
        }
    }

    private suspend fun bookReviews(bookId: String, cursor: String?, key: String?): SourceResult<NovelCommentPage> =
        commentResult("微信读书书评") {
            val position = cursor?.split(':', limit = 2)
            val offset = if (cursor == null) 0 else position?.firstOrNull()?.toIntOrNull()?.takeIf { it in 1..100 }
                ?: throw SourceException.ParseError("微信读书书评分页游标无效")
            val syncKey = position?.getOrNull(1)?.toLongOrNull() ?: 0L
            if (offset == 100) return@commentResult NovelCommentPage(emptyList())
            val json = gateway("/review/list", bookParams(bookId).put("reviewListType", 0)
                .put("count", minOf(20, 100 - offset)).put("maxIdx", offset).put("synckey", syncKey), key)
            val rows = json.getJSONArray("reviews").objects()
            val reviews = rows.mapNotNull { review(it) }
            val next = rows.lastOrNull()?.intOrNull("idx")?.takeIf { it > offset && it < 100 }
            val nextCursor = if (json.flag("reviewsHasMore") && next != null) "${next}:${json.optLong("synckey")}" else null
            NovelCommentPage(reviews, nextCursor != null, nextCursor, json.intOrNull("reviewsCnt"))
        }

    private fun review(row: JSONObject, web: Boolean = false): NovelCommentItem? {
        val wrapper = row.optJSONObject("review") ?: row.takeIf { web } ?: return null
        val review = wrapper.optJSONObject("review") ?: wrapper
        val reviewId = wrapper.stringOrNull("reviewId") ?: review.stringOrNull("reviewId") ?: return null
        val content = review.stringOrNull("content") ?: return null
        val author = review.optJSONObject("author") ?: wrapper.optJSONObject("author")
        val replies = wrapper.count("commentsCount")
        return NovelCommentItem(reviewId, author?.optString("name", "").orEmpty(), author?.stringOrNull("avatar"),
            content, quoteText = reviewQuote(review).takeIf { web }, likes = wrapper.count("likesCount"),
            replyCount = replies, createdAtText = reviewDate(review), providerId = id,
            canLoadMoreReplies = web && replies > 0)
    }

    private fun reviewQuote(row: JSONObject): String? = row.stringOrNull("abstract") ?: row.stringOrNull("markText")

    private fun reviewDate(row: JSONObject): String? =
        row.stringOrNull("createTime")?.toLongOrNull()?.takeIf { it in 1..253402300799L }?.let {
            SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(it * 1_000))
        }

    private fun webRequest(url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("User-Agent", WEB_UA)
        .header("Referer", webHost.toString())
        .build()

    private fun bookParams(bookId: String) = JSONObject().put("bookId", bookId)

    private suspend fun gateway(api: String, params: JSONObject = JSONObject(), key: String? = null): JSONObject {
        val token = key ?: readKey()
        if (token.isNullOrBlank()) throw SourceException.ParseError("请先在设置中配置微信读书 API Key")
        if (token.any { it !in '!'..'~' }) throw SourceException.ParseError("微信读书 API Key 格式无效")
        params.put("api_name", api).put("skill_version", "1.0.7")
        val request = Request.Builder().url(endpoint).header("Authorization", "Bearer $token")
            .post(params.toString().toRequestBody("application/json".toMediaType())).build()
        val json = transport.json(request)
        if (json.intOrNull("errcode") in STALE_CODES) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, "微信读书")
        }
        if (listOf("errcode", "code", "status_code").mapNotNull(json::intOrNull).any { it != 0 && it != 200 } ||
            json.optBoolean("success", true).not()) {
            throw SourceException.ParseError("微信读书未能处理请求，请检查授权或稍后重试")
        }
        return json.optJSONObject("data") ?: json
    }

    internal companion object {
        const val PUBLIC_CHAPTER_ID = "public"
        private const val PUBLIC_TTL_MS = 6 * 60 * 60_000L
        private val STALE_CODES = setOf(-2010, -2012)
        private val BOOK_SCOPES = setOf(0, 3, 10, 16, 17)
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun rawBookId(encoded: String): String = encoded.substringBefore('|').trim()
        fun detailToken(encoded: String): String? =
            encoded.substringAfter('|', "").trim().takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }

        fun extractDetailToken(deepLink: String?): String? {
            if (deepLink.isNullOrBlank()) return null
            return deepLink.toHttpUrlOrNull()?.queryParameter("v")
                ?.trim()?.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }
        }
    }
}
