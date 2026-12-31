package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Cookie

class WeReadCommentProvider internal constructor(
    private val readKey: suspend () -> String?,
    client: OkHttpClient,
    private val endpoint: HttpUrl,
    private val webHost: HttpUrl = "https://weread.qq.com/".toHttpUrl(),
    minimumIntervalMs: Long = 400,
    private val readCookies: suspend () -> String? = { null },
    private val dataCache: CommentCacheStore? = null,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val saveCookies: suspend (String) -> Unit = {},
) : NovelCommentProvider {
    constructor(secretStore: CommentSecretStore) : this(secretStore, null)

    internal constructor(secretStore: CommentSecretStore, dataCache: CommentCacheStore?) : this(
        secretStore::readWeReadApiKey,
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://i.weread.qq.com/api/agent/gateway".toHttpUrl(),
        "https://weread.qq.com/".toHttpUrl(),
        readCookies = { secretStore.readCookies("weread") },
        dataCache = dataCache,
        saveCookies = { secretStore.saveCookies("weread", it) },
    )

    override val id = "weread"
    override val name = "微信读书"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val publicDetailTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val publicChaptersTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val webSessionTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val reviewCountLock = Mutex()
    private val reviewCounts = LinkedHashMap<String, Pair<Long, Int>>(16, 0.75f, true)
    private val publicDetailLock = Mutex()
    private val publicDetails = LinkedHashMap<String, Pair<Long, PublicBookSnapshot>>(16, 0.75f, true)
    private val publicMarks = LinkedHashMap<String, Pair<Long, JSONObject>>(16, 0.75f, true)
    private val reviewRevision = AtomicLong(0)
    private var countsRevision = 0L
    private val publicChaptersLock = Mutex()
    private val publicChapterCache = LinkedHashMap<String, Pair<Long, List<CommentRemoteChapter>>>(16, 0.75f, true)
    private val chapterMetaLock = Any()
    private val chapterMetaCache = LinkedHashMap<String, List<WeReadChapterMeta>>(24, 0.75f, true)
    private val publicPageLock = Mutex()
    private val publicPages = LinkedHashMap<String, Pair<Long, JSONObject>>(16, 0.75f, true)
    private val thoughtLock = Mutex()
    private val thoughtCache = LinkedHashMap<Triple<String, Int, String?>, CachedThoughts>(16, 0.75f, true)
    private val webRequestLock = Mutex()
    private val authLock = Any()
    private val expired = MutableStateFlow(false)
    internal val sessionExpired = expired.asStateFlow()

    private data class CachedThoughts(val revision: Long, val expiresAt: Long, val page: NovelCommentPage)

    private data class WeReadChapterMeta(
        val chapterId: String, val title: String, val order: Int, val level: Int,
    )

    private data class PublicHighlight(
        val chapterId: String?, val paragraph: ParagraphCommentSummary, val item: NovelCommentItem,
    )

    private data class PublicBookSnapshot(
        val chapters: List<CommentRemoteChapter>,
        val highlightsByChapter: Map<String, List<PublicHighlight>>,
        val allHighlights: List<PublicHighlight>,
        val reviews: List<NovelCommentItem>,
        val totalReviews: Int,
        val chapterMeta: List<WeReadChapterMeta> = emptyList(),
    )

    internal suspend fun isConfigured(): Boolean = !readKey().isNullOrBlank()
    internal suspend fun isWebLoggedIn(): Boolean = activeCookies() != null

    private suspend fun activeCookies(): String? = readCookies()?.takeIf {
        !expired.value && CommentLoginSpec.WEREAD.isLoggedIn(parseCookieMap(it))
    }

    internal suspend fun invalidateCaches() {
        transport.credentialsChanged()
        webSessionTransport.credentialsChanged()
        val current = synchronized(authLock) {
            reviewRevision.incrementAndGet().also { expired.value = false }
        }
        thoughtLock.withLock { thoughtCache.clear() }
        reviewCountLock.withLock {
            reviewCounts.clear()
            countsRevision = current
        }
    }

    internal suspend fun invalidateReviewCount(bookId: String) {
        val rawBookId = rawBookId(bookId)
        thoughtLock.withLock { thoughtCache.keys.removeAll { it.first == rawBookId } }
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
            val key = readKey()?.takeIf { it.isNotBlank() && activeCookies() == null }
            if (key != null) {
                gateway("/book/chapterinfo", bookParams(rawBookId(bookId)), key).getJSONArray("chapters").objects()
                    .mapIndexedNotNull { index, chapter ->
                        val uid = chapter.stringOrNull("chapterUid")?.toIntOrNull()?.takeIf { it > 0 }
                            ?: return@mapIndexedNotNull null
                        val title = chapter.stringOrNull("title") ?: return@mapIndexedNotNull null
                        CommentRemoteChapter(uid.toString(), title, chapter.optInt("chapterIdx", index))
                    }
            } else {
                val rawId = rawBookId(bookId)
                val cookies = activeCookies()
                if (cookies != null) {
                    val chapters = commentResult("微信读书目录") { webChapters(rawId, cookies) }.getOrNull()
                    if (!chapters.isNullOrEmpty()) return@commentResult chapters
                }
                val public = commentResult("微信读书目录") { publicWebChapters(rawId) }.getOrNull().orEmpty()
                // The repository tries real titles first and uses this anchor for unmatched editions.
                listOf(CommentRemoteChapter(PUBLIC_CHAPTER_ID, "全书热门划线与书评", 0)) + public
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
        val cookies = activeCookies()
        if (cookies != null) {
            val result = commentResult("微信读书想法") { webSummary(bookId, chapterId, cookies) }
            result.getOrNull()?.let { return@commentResult it }
            return@commentResult guestFallback(bookId, chapterId, result)
        }
        if (key == null || chapterId == PUBLIC_CHAPTER_ID || expired.value) {
            return@commentResult publicSummary(bookId, chapterId, loadPublicBookSnapshot(bookId))
                .copy(sessionStale = expired.value)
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
        val summary = publicSummary(bookId, chapterId, loggedInSnapshot(bookId, marks, null, fetchGuestIfEmpty = false))
        summary.copy(bookReviewCount = reviewCount ?: summary.bookReviewCount, notice = notice)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("微信读书书评") {
            val rawId = rawBookId(bookId)
            val cookies = activeCookies()
            if (cookies != null) {
                val page = commentResult("微信读书书评") { webBookReviews(rawId, cursor, cookies) }
                page.getOrNull()?.let { return@commentResult it }
                if (cursor != null) return@commentResult page.commentValue()
            }
            val key = readKey()?.takeIf { it.isNotBlank() && !expired.value }
            if (key != null && (cursor != null || detailToken(bookId) == null)) {
                return@commentResult bookReviews(rawId, cursor, key).commentValue()
            }
            if (cursor != null) return@commentResult NovelCommentPage(emptyList())
            val public = publicDetail(bookId)
            if (public is SourceResult.Error && key != null) return@commentResult bookReviews(rawId, null, key).commentValue()
            val detail = public?.commentValue()
            val snapshot = parsePublicSnapshot(null, detail)
            NovelCommentPage(snapshot.reviews, totalCount = snapshot.totalReviews)
        }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> = commentResult("微信读书想法") {
        val cookies = activeCookies() ?: return@commentResult NovelCommentPage(emptyList())
        val uid = chapterUid(chapterId) ?: bookmarkChapterUid(anchorId)
            ?: return@commentResult NovelCommentPage(emptyList())
        webThoughts(rawBookId(bookId), uid, cookies, cursor)
    }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
        getParagraphComments(bookId, chapterId, 0, null, cursor)

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("微信读书回复") {
        val cookies = activeCookies() ?: return@commentResult NovelCommentReplyPage(emptyList())
        val rawId = rawBookId(bookId)
        if (cursor == null) {
            val url = webHost.newBuilder().addPathSegments("web/review/single")
                .addQueryParameter("reviewId", commentId).addQueryParameter("commentsCount", "20")
                .addQueryParameter("synckey", "0").build()
            val json = webJson(url, rawId, cookies)
            val rows = json.optJSONArray("comments") ?: json.optJSONObject("review")?.optJSONArray("comments")
            val items = rows?.objects().orEmpty().mapNotNull(::reviewReply).distinctBy { it.id }
            val total = json.intOrNull("commentsCount")
            val next = items.size.toString().takeIf { items.isNotEmpty() && total != null && items.size < total }
            NovelCommentReplyPage(items, next)
        } else {
            val offset = cursor.toIntOrNull()?.takeIf { it > 0 }
                ?: throw SourceException.ParseError("微信读书回复分页游标无效")
            val url = webHost.newBuilder().addPathSegments("web/review/commentloadmore")
                .addQueryParameter("reviewId", commentId)
                .addQueryParameter("commentsMaxIdx", offset.toString())
                .addQueryParameter("commentsCount", "20")
                .addQueryParameter("synckey", "0").build()
            val json = webJson(url, rawId, cookies)
            val rows = json.optJSONArray("comments")
            val items = rows?.objects().orEmpty().mapNotNull(::reviewReply).distinctBy { it.id }
            val hasMore = json.flag("commentsHasMore")
            val total = json.intOrNull("commentsCount")
            val nextOffset = offset + 20
            val next = nextOffset.toString().takeIf {
                hasMore && items.isNotEmpty() && (total == null || nextOffset < total)
            }
            NovelCommentReplyPage(items, next)
        }
    }

    private fun reviewReply(row: JSONObject): NovelCommentReply? {
        val comment = row.optJSONObject("comment") ?: row
        val replyId = comment.stringOrNull("commentId") ?: row.stringOrNull("commentId") ?: return null
        val content = comment.stringOrNull("content")?.trim() ?: return null
        val replyAuthor = comment.optJSONObject("replyAuthor") ?: row.optJSONObject("replyAuthor")
        val author = comment.optJSONObject("author") ?: row.optJSONObject("author")
        return NovelCommentReply(replyId, author?.stringOrNull("name").orEmpty(),
            replyAuthor?.stringOrNull("name"), content, comment.count("likesCount"), reviewDate(comment))
    }

    private suspend fun webChapters(bookId: String, cookies: String): List<CommentRemoteChapter> {
        val url = webHost.newBuilder().addPathSegments("web/book/chapterInfos").build()
        return parseChapterResponse(webJson(url, bookId, cookies, chapterRequest(bookId)), bookId)
    }

    private fun chapterRequest(bookId: String) = JSONObject().put("bookIds", JSONArray(listOf(bookId)))

    private fun parseChapterResponse(json: JSONObject, bookId: String? = null): List<CommentRemoteChapter> {
        val updated = json.optJSONArray("data")?.optJSONObject(0)?.optJSONArray("updated") ?: json.optJSONArray("updated")
        val rows = updated?.objects().orEmpty()
        if (bookId != null && rows.isNotEmpty()) {
            val meta = parseChapterMeta(rows)
            if (meta.isNotEmpty()) synchronized(chapterMetaLock) {
                chapterMetaCache[rawBookId(bookId)] = meta
                if (chapterMetaCache.size > 24) chapterMetaCache.remove(chapterMetaCache.keys.first())
            }
        }
        return parseChapters(rows)
    }

    private suspend fun publicWebChapters(bookId: String): List<CommentRemoteChapter> = publicChaptersLock.withLock {
        publicChapterCache[bookId]?.takeIf { clock() < it.first }?.let { return@withLock it.second }
        val key = JSONArray(listOf("chapters", "weread-public", bookId)).toString()
        val cached = dataCache?.getProviderDataWithTtl(key)
        val json = cached?.second ?: run {
            val url = webHost.newBuilder().addPathSegments("web/book/publicchapterInfos").build()
            publicChaptersTransport.json(webRequest(url).newBuilder()
                .post(chapterRequest(bookId).toString().toRequestBody("application/json".toMediaType())).build())
        }
        val chapters = parseChapterResponse(json, bookId)
        if (chapters.isNotEmpty()) {
            if (cached == null) dataCache?.putProviderData(key, json, PUBLIC_CHAPTER_TTL_MS)
            publicChapterCache[bookId] = (clock() + (cached?.first ?: PUBLIC_CHAPTER_TTL_MS)) to chapters
            if (publicChapterCache.size > 24) publicChapterCache.remove(publicChapterCache.keys.first())
        }
        chapters
    }

    private suspend fun webSummary(bookId: String, chapterId: String, cookies: String): ChapterCommentSummary {
        val rawId = rawBookId(bookId)
        val revision = reviewRevision.get()
        val chapterUid = chapterUid(chapterId)
        val marks = commentResult("微信读书热门划线") {
            val url = bookmarksUrl(rawId).apply {
                if (chapterUid != null) addQueryParameter("chapterUid", chapterUid.toString())
            }.build()
            webJson(url, rawId, cookies, maxBytes = BOOKMARKS_MAX_BYTES).getJSONObject("bestBookMarks")
        }
        if (marks.isCredentialError()) marks.commentValue()

        val snapshot = if (marks is SourceResult.Success) {
            loggedInSnapshot(bookId, marks.data, publicDetail(bookId)?.getOrNull())
        } else {
            commentResult("微信读书热门划线") { loadPublicBookSnapshot(bookId) }.getOrNull()
        }
        val summary = publicSummary(bookId, chapterId, snapshot ?: parsePublicSnapshot(null, null))
        val chapterUids = if (chapterUid != null) listOf(chapterUid) else {
            summary.paragraphSummaries.mapNotNull { bookmarkChapterUid(it.anchorId) ?: it.chapterUid }.distinct().take(2)
        }
        val batches = chapterUids.mapNotNull { uid ->
            val result = commentResult("微信读书想法") { webThoughts(rawId, uid, cookies) }
            if (result.isCredentialError()) result.commentValue()
            result.getOrNull()
        }
        val thoughts = batches.flatMap { it.items }.distinctBy { it.id }
        if (snapshot == null && thoughts.isEmpty()) marks.commentValue()

        val reviewCount = if (summary.bookReviewCount > 0) summary.bookReviewCount else {
            cachedReviewCount(rawId, revision) {
                commentResult("微信读书书评") { webBookReviews(rawId, null, cookies) }
            }.let { result ->
                if (result.isCredentialError()) result.commentValue()
                result.getOrNull() ?: 0
            }
        }
        return mergeThoughts(summary, thoughts).copy(bookReviewCount = reviewCount,
            chapterCommentCount = if (chapterUid != null) maxOf(thoughts.size, batches.sumOf { it.totalCount ?: it.items.size }) else 0,
            chapterCountPartial = chapterUid != null && (batches.isEmpty() || batches.any { it.hasMore }))
    }

    internal suspend fun attachInferredChapterThoughts(
        summary: ChapterCommentSummary, chapterUids: List<Int>,
    ): ChapterCommentSummary {
        val cookies = activeCookies() ?: return summary
        val targets = chapterUids.filter { it > 0 }.distinct().take(10)
        if (targets.isEmpty()) return summary
        val covered = summary.quotedComments.mapNotNull { it.chapterUid }.toSet()
        if (targets.all { it in covered }) return summary
        val rawId = rawBookId(summary.remoteBookId)
        val batches = targets.mapNotNull { uid ->
            val result = commentResult("微信读书想法") { webThoughts(rawId, uid, cookies) }
            if (result.isCredentialError()) result.commentValue()
            result.getOrNull()
        }
        val thoughts = batches.flatMap { it.items }.distinctBy { it.id }
        if (thoughts.isEmpty()) return summary
        val highlightIds = summary.highlights.mapTo(HashSet()) { it.id }
        val baseAnchors = summary.paragraphSummaries.filter {
            it.pillKind == PillKind.HIGHLIGHT || it.anchorId in highlightIds
        }.map { anchor ->
            if (anchor.anchorId in highlightIds && anchor.pillKind == PillKind.COMMENT) {
                val originalCount = anchor.quotes.firstOrNull()?.count ?: anchor.count
                anchor.copy(count = originalCount, pillKind = PillKind.HIGHLIGHT)
            } else anchor
        }
        val baseSummary = summary.copy(paragraphSummaries = baseAnchors, quotedComments = emptyList())
        return mergeThoughts(baseSummary, thoughts).copy(
            remoteChapterId = targets.singleOrNull()?.toString() ?: summary.remoteChapterId,
            chapterCommentCount = maxOf(thoughts.size, batches.sumOf { it.totalCount ?: it.items.size }),
            chapterCountPartial = batches.any { it.hasMore },
        )
    }

    private class OrphanGroup(
        val anchorId: String,
        val chapterUid: Int?,
        var quoteRange: String?,
        var quoteText: String,
        val thoughts: MutableList<NovelCommentItem>,
    )

    private fun mergeThoughts(summary: ChapterCommentSummary, thoughts: List<NovelCommentItem>): ChapterCommentSummary {
        val attached = mutableMapOf<Int, MutableList<NovelCommentItem>>()
        val orphanGroups = mutableListOf<OrphanGroup>()
        val anchors = summary.paragraphSummaries
        val quoted = thoughts.map { thought ->
            val thoughtRange = CommentMatcher.parseQuoteRange(thought.quoteRange)
            val best = anchors.indices.mapNotNull { index ->
                val anchor = anchors[index]
                if (anchor.chapterUid != null && anchor.chapterUid != thought.chapterUid) return@mapNotNull null
                val sameChapter = anchor.chapterUid != null && anchor.chapterUid == thought.chapterUid
                val score = CommentMatcher.quoteScore(thought.quoteText, anchor.quoteText,
                    thought.quoteRange, anchor.quoteRange, sameChapter)
                if (score < CommentMatcher.QUOTE_MATCH_THRESHOLD) return@mapNotNull null
                val range = CommentMatcher.parseQuoteRange(anchor.quoteRange)
                val overlap = if (sameChapter && range != null && thoughtRange != null)
                    CommentMatcher.quoteRangeOverlap(range, thoughtRange) else 0f
                val distance = if (sameChapter && range != null && thoughtRange != null)
                    kotlin.math.abs(range.first.toLong() - thoughtRange.first) else Long.MAX_VALUE
                AnchorMatch(index, score, overlap, distance)
            }.maxWithOrNull(compareBy<AnchorMatch> { it.score }.thenBy { it.overlap }.thenByDescending { it.distance })
            val anchorId = if (best != null) {
                attached.getOrPut(best.index, ::mutableListOf).add(thought)
                anchors[best.index].anchorId
            } else thought.quoteText?.takeIf(String::isNotBlank)?.let { quote ->
                val existing = orphanGroups.maxByOrNull { group ->
                    if (group.chapterUid != null && thought.chapterUid != null && group.chapterUid != thought.chapterUid) {
                        return@maxByOrNull 0f
                    }
                    val sameChapter = group.chapterUid != null && group.chapterUid == thought.chapterUid
                    CommentMatcher.quoteScore(quote, group.quoteText, thought.quoteRange, group.quoteRange, sameChapter)
                }?.takeIf { group ->
                    val sameChapter = group.chapterUid != null && group.chapterUid == thought.chapterUid
                    CommentMatcher.quoteScore(quote, group.quoteText, thought.quoteRange, group.quoteRange, sameChapter) >=
                        CommentMatcher.QUOTE_MATCH_THRESHOLD
                }
                if (existing != null) {
                    existing.thoughts += thought
                    if (quote.length > existing.quoteText.length) {
                        existing.quoteText = quote
                        if (thought.quoteRange != null) existing.quoteRange = thought.quoteRange
                    } else if (existing.quoteRange == null && thought.quoteRange != null) {
                        existing.quoteRange = thought.quoteRange
                    }
                    existing.anchorId
                } else {
                    OrphanGroup(thought.id, thought.chapterUid, thought.quoteRange, quote, mutableListOf(thought))
                        .also { orphanGroups += it }.anchorId
                }
            }
            thought.copy(paragraphAnchorId = anchorId)
        }
        val orphans = orphanGroups.map { group ->
            val avatars = group.thoughts.mapNotNull { it.avatarUrl }.distinct().take(3)
            ParagraphCommentSummary(null, group.quoteText, group.thoughts.size, group.anchorId,
                quotes = listOf(QuoteHeat(group.quoteText, group.thoughts.size, avatars)),
                pillKind = PillKind.COMMENT, quoteRange = group.quoteRange, chapterUid = group.chapterUid)
        }
        val merged = anchors.mapIndexed { index, anchor ->
            val matches = attached[index] ?: return@mapIndexed anchor
            val avatars = matches.mapNotNull { it.avatarUrl }
            anchor.copy(count = matches.size, pillKind = PillKind.COMMENT, quotes = anchor.quotes.map {
                it.copy(avatars = (avatars + it.avatars).distinct().take(3))
            })
        }
        return summary.copy(paragraphSummaries = merged + orphans, quotedComments = quoted)
    }

    private data class AnchorMatch(val index: Int, val score: Float, val overlap: Float, val distance: Long)

    private suspend fun webThoughts(bookId: String, chapterUid: Int, cookies: String, cursor: String? = null): NovelCommentPage =
        thoughtLock.withLock {
            val key = Triple(bookId, chapterUid, cursor)
            val revision = reviewRevision.get()
            if (expired.value) throw staleSession()
            thoughtCache[key]?.takeIf { it.revision == revision && clock() < it.expiresAt }
                ?.let { return@withLock it.page }
            val position = cursor?.split(':')
            var offset = if (cursor == null) 0 else position?.firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }
                ?: throw SourceException.ParseError("想法分页游标无效")
            var syncKey = position?.getOrNull(1)?.toLongOrNull() ?: 0L
            var mode = position?.getOrNull(2)?.toIntOrNull()?.takeIf { it == 0 } ?: 3
            var continuation: String? = null
            val thoughts = mutableListOf<NovelCommentItem>()
            var rowsRead = 0
            var chapterTotalCount = 0
            // Leave time for the rest of the chapter summary within the aggregate timeout.
            val started = clock()
            while (rowsRead < 200 && (rowsRead == 0 || clock() - started < 2500L)) {
                continuation = null
                val url = webHost.newBuilder().addPathSegments("web/review/list")
                    .addQueryParameter("bookId", bookId).addQueryParameter("listType", "8")
                    .addQueryParameter("listMode", mode.toString()).addQueryParameter("chapterUid", chapterUid.toString())
                    .apply {
                        if (offset > 0) {
                            addQueryParameter("maxIdx", offset.toString())
                            addQueryParameter("count", "20")
                        }
                    }
                    .addQueryParameter("synckey", syncKey.toString()).build()
                val json = webJson(url, bookId, cookies, maxBytes = THOUGHTS_MAX_BYTES)
                chapterTotalCount = maxOf(chapterTotalCount, json.intOrNull("chapterTotalCount") ?: 0)
                val reviews = json.getJSONArray("reviews")
                if (reviews.length() == 0 && offset == 0 && mode == 3) {
                    mode = 0
                    continue
                }
                if (reviews.length() == 0) break
                val rows = reviews.objects()
                rowsRead += reviews.length()
                for (row in rows) {
                    val thought = review(row, web = true) ?: continue
                    if (thought.chapterUid == null || thought.chapterUid == chapterUid) {
                        thoughts += thought.copy(chapterUid = chapterUid)
                    }
                }
                if (!json.flag("hasMore") && !json.flag("reviewsHasMore")) break
                val next = nextReviewIndex(json, rows, offset) ?: break
                offset = next
                syncKey = json.stringOrNull("synckey")?.toLongOrNull() ?: syncKey
                continuation = "$offset:$syncKey:$mode"
            }
            val deduped = thoughts.distinctBy { it.id }
            val totalCount = maxOf(deduped.size, chapterTotalCount).takeIf { deduped.isNotEmpty() || chapterTotalCount > 0 }
            NovelCommentPage(deduped, continuation != null, continuation, totalCount).also {
                if (revision == reviewRevision.get()) {
                    thoughtCache[key] = CachedThoughts(revision, clock() + 10 * 60_000L, it)
                    if (thoughtCache.size > 48) thoughtCache.remove(thoughtCache.keys.first())
                }
            }
        }

    private fun nextReviewIndex(json: JSONObject, rows: List<JSONObject>, offset: Int): Int? =
        json.intOrNull("maxIdx")?.takeIf { it > offset }
            ?: rows.lastOrNull()?.intOrNull("idx")?.takeIf { it > offset }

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
        val next = nextReviewIndex(json, rows, offset)
        val more = json.flag("reviewsHasMore") || json.flag("hasMore")
        val nextCursor = next?.takeIf { more && reviews.isNotEmpty() }?.let { "$it:${json.optLong("synckey")}" }
        return NovelCommentPage(reviews, nextCursor != null, nextCursor, json.intOrNull("reviewsCnt") ?: reviews.size)
    }

    private fun staleSession() =
        SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, "请重新登录微信读书")

    private fun JSONObject.weReadError() = intOrNull("errCode") ?: intOrNull("errcode")

    private suspend fun renewWebSession(cookies: String, requestPath: String): Pair<String?, Boolean> {
        val cookieMap = parseCookieMap(cookies)
        if (cookieMap["wr_rt"].isNullOrBlank()) return null to false
        val renewalUrl = webHost.newBuilder().addPathSegments("web/login/renewal").build()
        val body = JSONObject()
            .put("rq", URLEncoder.encode(requestPath, "UTF-8"))
            .put("ql", cookieMap["wr_ql"]?.toIntOrNull() ?: 0)
        val request = webRequest(renewalUrl).newBuilder()
            .header("Cookie", cookies)
            .header("Origin", webHost.resolve("/").toString().trimEnd('/'))
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            val (raw, headers) = webSessionTransport.htmlWithHeaders(request, Charsets.UTF_8)
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (json?.weReadError() in STALE_CODES) return null to true
            val merged = cookieMap.toMutableMap()
            for (header in headers.values("Set-Cookie")) {
                val cookie = Cookie.parse(renewalUrl, header) ?: continue
                if (cookie.expiresAt <= System.currentTimeMillis()) merged.remove(cookie.name)
                else merged[cookie.name] = cookie.value
            }
            if (CommentLoginSpec.WEREAD.isLoggedIn(merged) &&
                (json?.intOrNull("succ") == 1 || merged["wr_skey"] != cookieMap["wr_skey"])) {
                val header = merged.toCookieHeader()
                saveCookies(header)
                header to false
            } else {
                null to false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException.LoginError) {
            if (e.kind == SourceException.LoginFailureKind.CREDENTIALS) null to true else null to false
        } catch (_: Exception) {
            null to false
        }
    }

    private suspend fun webJson(
        url: HttpUrl, bookId: String, cookies: String, body: JSONObject? = null,
        maxBytes: Long = 2L * 1024 * 1024,
    ): JSONObject {
        check(cookies.isNotBlank())
        val revision = reviewRevision.get()
        return webRequestLock.withLock {
            if (expired.value || revision != reviewRevision.get() || cookies != activeCookies()) throw staleSession()
            var currentCookies = cookies
            var renewed = false
            while (true) {
                val request = webRequest(url).newBuilder().header("Cookie", currentCookies)
                    .header("Origin", webHost.resolve("/").toString().trimEnd('/'))
                    .header("Referer", webHost.newBuilder().addPathSegments("web/reader").addPathSegment(bookId).build().toString())
                    .header("Accept", "application/json").apply {
                        if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
                    }.build()
                try {
                    val json = webSessionTransport.json(request, checkServiceCodes = false, maxBytes = maxBytes)
                    if (revision != reviewRevision.get()) throw staleSession()
                    val code = json.weReadError()
                    val emptyReviewList = json.length() == 0 && url.encodedPath in REVIEW_LIST_PATHS
                    if (code in STALE_CODES || emptyReviewList) {
                        if (!renewed) {
                            renewed = true
                            val (nextCookies, staleCredentials) = renewWebSession(currentCookies, url.encodedPath)
                            if (nextCookies != null) {
                                currentCookies = nextCookies
                                continue
                            }
                            if (staleCredentials) {
                                synchronized(authLock) {
                                    if (revision == reviewRevision.get()) expired.value = true
                                }
                                throw staleSession()
                            }
                        }
                        if (code in STALE_CODES) throw staleSession()
                        throw SourceException.ParseError("微信读书返回空响应，请重试")
                    }
                    if (code != null && code != 0) throw SourceException.ParseError("微信读书暂时不可用")
                    return@withLock json.optJSONObject("data") ?: json
                } catch (error: SourceException.LoginError) {
                    if (error.kind == SourceException.LoginFailureKind.CREDENTIALS && !renewed) {
                        renewed = true
                        val (nextCookies, _) = renewWebSession(currentCookies, url.encodedPath)
                        if (nextCookies != null) {
                            currentCookies = nextCookies
                            continue
                        }
                    }
                    if (error.kind == SourceException.LoginFailureKind.CREDENTIALS) synchronized(authLock) {
                        if (revision == reviewRevision.get()) expired.value = true
                    }
                    throw error
                }
            }
            error("Unreachable")
        }
    }

    private suspend fun guestFallback(
        bookId: String, chapterId: String, failure: SourceResult<*>,
    ): ChapterCommentSummary {
        val stale = failure.isCredentialError() || expired.value
        val snapshot = commentResult(name) { loadPublicBookSnapshot(bookId) }
        if (snapshot is SourceResult.Error && stale && failure is SourceResult.Error) throw failure.exception
        return publicSummary(bookId, chapterId, snapshot.commentValue()).copy(sessionStale = stale)
    }

    private suspend fun loggedInSnapshot(
        bookId: String, marks: JSONObject?, detail: JSONObject?, fetchGuestIfEmpty: Boolean = true,
    ): PublicBookSnapshot {
        val rows = marks?.optJSONArray("items")?.objects().orEmpty()
        val loggedIn = parsePublicSnapshot(marks, detail, bookId)
        val public = if (rows.isEmpty() && fetchGuestIfEmpty && loggedIn.allHighlights.isEmpty()) {
            commentResult(name) { loadPublicBookSnapshot(bookId) }.getOrNull()
        } else {
            publicDetailLock.withLock { publicDetails[bookId]?.takeIf { clock() < it.first }?.second }
        } ?: return loggedIn
        val highlights = (loggedIn.allHighlights + public.allHighlights).distinctBy { it.item.id }
        return loggedIn.copy(
            chapters = (loggedIn.chapters + public.chapters).distinctBy { it.chapterId },
            highlightsByChapter = highlights.filter { it.chapterId != null }.groupBy { checkNotNull(it.chapterId) },
            allHighlights = highlights,
            reviews = loggedIn.reviews.ifEmpty { public.reviews },
            totalReviews = maxOf(loggedIn.totalReviews, public.totalReviews),
            chapterMeta = loggedIn.chapterMeta.ifEmpty { public.chapterMeta },
        )
    }

    private fun publicSummary(bookId: String, chapterId: String, snapshot: PublicBookSnapshot): ChapterCommentSummary {
        val metaList = snapshot.chapterMeta.sortedBy { it.order }
        val descendantIds = LinkedHashSet<String>()
        val selfIdx = metaList.indexOfFirst { it.chapterId == chapterId }
        if (selfIdx >= 0) {
            val selfLevel = metaList[selfIdx].level
            for (i in selfIdx + 1 until metaList.size) {
                if (metaList[i].level <= selfLevel) break
                descendantIds.add(metaList[i].chapterId)
            }
        }
        val alignedIds = buildSet {
            add(chapterId)
            addAll(descendantIds)
        }
        val aligned = alignedIds.flatMap { snapshot.highlightsByChapter[it].orEmpty() }.distinctBy { it.item.id }
        val chapterOrder = snapshot.chapters.associate { it.chapterId to it.order }
        val order = chapterOrder[chapterId]
        val nearby = if (order == null) emptyList() else snapshot.allHighlights.filter { highlight ->
            highlight.chapterId !in alignedIds &&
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
            transport.json(webRequest(bookmarksUrl(raw).build()), maxBytes = BOOKMARKS_MAX_BYTES)
                .getJSONObject("bestBookMarks")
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
        val snapshot = parsePublicSnapshot(marks, detail?.getOrNull(), bookId)
        publicDetails[bookId] = expiresAt to snapshot
        if (publicDetails.size > 24) publicDetails.remove(publicDetails.keys.first())
        snapshot
    }

    private fun bookmarksUrl(bookId: String) = webHost.newBuilder().addPathSegments("web/book/bestbookmarks")
        .addQueryParameter("bookId", bookId).addQueryParameter("maxIdx", "0").addQueryParameter("count", "1000")

    private suspend fun publicDetail(bookId: String): SourceResult<JSONObject>? =
        detailToken(bookId)?.let { token ->
            commentResult("微信读书书评") {
                publicPageLock.withLock {
                    publicPages[bookId]?.takeIf { clock() < it.first }?.let { return@withLock it.second }
                    val key = JSONArray(listOf("detail", "weread-public", bookId)).toString()
                    val cached = dataCache?.getProviderDataWithTtl(key)
                    val detail = cached?.second ?: run {
                        val url = webHost.newBuilder().addPathSegment("book-detail")
                            .addQueryParameter("type", "1").addQueryParameter("v", token).build()
                        val html = publicDetailTransport.html(webRequest(url), Charsets.UTF_8)
                        val book = WeReadNuxtParser.parseState(html)?.optJSONArray("data")?.optJSONObject(0)
                            ?: throw SourceException.ParseError("微信读书公开页面缺少书籍数据")
                        JSONObject().put("reviewData", book.optJSONObject("reviewData"))
                            .put("bestBookMarks", book.optJSONObject("bestBookMarks"))
                    }
                    if (cached == null) dataCache?.putProviderData(key, detail, PUBLIC_REVIEW_TTL_MS)
                    publicPages[bookId] = (clock() + (cached?.first ?: PUBLIC_REVIEW_TTL_MS)) to detail
                    if (publicPages.size > 24) publicPages.remove(publicPages.keys.first())
                    detail
                }
            }
        }

    private fun parsePublicSnapshot(bookmarks: JSONObject?, detail: JSONObject?, bookId: String? = null): PublicBookSnapshot {
        val fallback = detail?.optJSONObject("bestBookMarks")
        val chapterRows = bookmarks?.optJSONArray("chapters")?.objects().orEmpty() +
            fallback?.optJSONArray("chapters")?.objects().orEmpty()
        val chapters = parseChapters(chapterRows)
        val cachedMeta = bookId?.let { synchronized(chapterMetaLock) { chapterMetaCache[rawBookId(it)] } }.orEmpty()
        val rawMeta = parseChapterMeta(chapterRows)
        val hasExplicitLevels = chapterRows.any { it.has("level") }
        val chapterMeta = when {
            cachedMeta.isNotEmpty() && !hasExplicitLevels -> cachedMeta
            rawMeta.isNotEmpty() -> {
                val cachedById = cachedMeta.associateBy { it.chapterId }
                rawMeta.map { m ->
                    val cached = cachedById[m.chapterId]
                    if (!hasExplicitLevels && cached != null) m.copy(level = cached.level, order = cached.order) else m
                }.sortedBy { it.order }
            }
            else -> cachedMeta
        }
        val chapterLabels = buildChapterLabels(chapterMeta)
        fun parseHighlights(data: JSONObject?) = data?.optJSONArray("items")?.objects().orEmpty().mapNotNull { row ->
            val quote = row.stringOrNull("markText") ?: return@mapNotNull null
            val explicitId = row.stringOrNull("bookmarkId")
            val uid = row.intOrNull("chapterUid")?.takeIf { it > 0 } ?: bookmarkChapterUid(explicitId)
            val range = row.stringOrNull("range") ?: explicitId?.split('_', limit = 3)?.getOrNull(2)
                ?.takeIf { CommentMatcher.parseQuoteRange(it) != null }
            val bookmarkId = explicitId ?: range?.let { "_${uid ?: 0}_$it" } ?: return@mapNotNull null
            val count = row.count("totalCount")
            val avatars = row.optJSONArray("users")?.objects().orEmpty()
                .mapNotNull { it.stringOrNull("avatar") }.distinct().take(5)
            PublicHighlight(uid?.toString(), ParagraphCommentSummary(null, quote, count, bookmarkId,
                quotes = listOf(QuoteHeat(quote, count, avatars)), pillKind = PillKind.HIGHLIGHT,
                quoteRange = range, chapterUid = uid),
                NovelCommentItem(bookmarkId, "", content = quote, quoteText = quote, likes = count, isHot = true,
                    providerId = id, highlightAvatars = avatars, quoteRange = range, chapterUid = uid,
                    chapterTitle = uid?.toString()?.let { chapterLabels[it] }))
        }.distinctBy { it.item.id }.take(1000)
        val highlights = (parseHighlights(bookmarks) + parseHighlights(fallback)).distinctBy { it.item.id }.distinctBy {
            val range = it.paragraph.quoteRange
            if (it.chapterId != null && range != null) it.chapterId to range else null to it.item.id
        }

        val rd = detail?.optJSONObject("reviewData")
        val reviews = rd?.optJSONArray("reviews")?.objects().orEmpty()
            .mapNotNull { review(it, web = true, loadReplies = false) }.distinctBy { it.id }.sortedByDescending { it.likes }
        val totalReviews = rd?.intOrNull("reviewsCnt")?.coerceAtLeast(reviews.size) ?: reviews.size
        return PublicBookSnapshot(
            chapters = chapters,
            highlightsByChapter = highlights.mapNotNull { highlight -> highlight.chapterId?.let { it to highlight } }
                .groupBy({ it.first }, { it.second }),
            allHighlights = highlights,
            reviews = reviews,
            totalReviews = totalReviews,
            chapterMeta = chapterMeta,
        )
    }

    private fun parseChapterMeta(rows: List<JSONObject>): List<WeReadChapterMeta> = rows.mapIndexedNotNull { idx, row ->
        val uid = row.intOrNull("chapterUid")?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
        val title = row.stringOrNull("title") ?: return@mapIndexedNotNull null
        WeReadChapterMeta(uid.toString(), title, row.optInt("chapterIdx", idx + 1), row.optInt("level", 1))
    }.distinctBy { it.chapterId }.sortedBy { it.order }

    private fun buildChapterLabels(meta: List<WeReadChapterMeta>): Map<String, String> {
        val labels = HashMap<String, String>(meta.size)
        var parentTitle: String? = null
        for (item in meta) {
            if (item.level <= 1) {
                parentTitle = item.title.trim().takeIf { it.isNotEmpty() }
                labels[item.chapterId] = item.title
            } else {
                val child = item.title.trim()
                val parent = parentTitle
                labels[item.chapterId] = if (parent != null && child.isNotEmpty() && !child.startsWith(parent)) {
                    "$parent · $child"
                } else child
            }
        }
        return labels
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

    private fun review(row: JSONObject, web: Boolean = false, loadReplies: Boolean = web): NovelCommentItem? {
        val wrapper = row.optJSONObject("review") ?: row.takeIf { web } ?: return null
        val review = wrapper.optJSONObject("review") ?: wrapper
        val shapes = listOf(row, wrapper, review).distinct()
        val reviewId = review.stringOrNull("reviewId") ?: wrapper.stringOrNull("reviewId")
            ?: row.stringOrNull("reviewId") ?: return null
        val content = review.stringOrNull("content")?.trim() ?: return null
        val author = shapes.asReversed().firstNotNullOfOrNull { it.optJSONObject("author") }
        val replyCount = shapes.firstNotNullOfOrNull { it.intOrNull("commentsCount") }?.coerceAtLeast(0) ?: 0
        val replies = if (web) shapes.firstNotNullOfOrNull {
            it.optJSONArray("comments") ?: it.optJSONArray("commentsForList")
        }?.objects().orEmpty().mapNotNull(::reviewReply).distinctBy { it.id }.take(2) else emptyList()
        val quote = if (web) shapes.asReversed().firstNotNullOfOrNull {
            (it.stringOrNull("abstract") ?: it.stringOrNull("markText"))?.trim()
        } else null
        val likes = shapes.firstNotNullOfOrNull { it.intOrNull("likesCount") }?.coerceAtLeast(0) ?: 0
        val rating = if (web) shapes.asReversed().firstNotNullOfOrNull {
            it.intOrNull("star")?.takeIf { s -> s in 10..100 }?.div(10)
        } else null
        return NovelCommentItem(reviewId, author?.stringOrNull("name").orEmpty(), author?.stringOrNull("avatar"),
            content, quoteText = quote, likes = likes, replyCount = replyCount,
            createdAtText = shapes.asReversed().firstNotNullOfOrNull(::reviewDate), providerId = id,
            replies = replies, canLoadMoreReplies = loadReplies && replyCount > replies.size,
            ratingOutOfTen = rating,
            quoteRange = shapes.asReversed().firstNotNullOfOrNull { it.stringOrNull("range") }.takeIf { web },
            chapterUid = shapes.asReversed().firstNotNullOfOrNull { it.intOrNull("chapterUid")?.takeIf { uid -> uid > 0 } }
                .takeIf { web })
    }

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
        if (json.weReadError() in STALE_CODES) {
            throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, "微信读书")
        }
        if (listOfNotNull(json.weReadError(), json.intOrNull("code"), json.intOrNull("status_code")).any { it != 0 && it != 200 } ||
            json.optBoolean("success", true).not()) {
            throw SourceException.ParseError("微信读书未能处理请求，请检查授权或稍后重试")
        }
        return json.optJSONObject("data") ?: json
    }

    internal companion object {
        const val PUBLIC_CHAPTER_ID = "public"
        private const val PUBLIC_TTL_MS = 6 * 60 * 60_000L
        private const val PUBLIC_REVIEW_TTL_MS = 24 * 60 * 60_000L
        private const val PUBLIC_CHAPTER_TTL_MS = 7 * PUBLIC_REVIEW_TTL_MS
        private const val THOUGHTS_MAX_BYTES = 4L * 1024 * 1024
        private const val BOOKMARKS_MAX_BYTES = 4L * 1024 * 1024
        private val REVIEW_LIST_PATHS = setOf("/web/review/list", "/web/review/list/best")
        private val STALE_CODES = setOf(-2010, -2012)
        private val BOOK_SCOPES = setOf(0, 3, 10, 16, 17)
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private fun chapterUid(id: String?) = id?.toIntOrNull()?.takeIf { it > 0 }

        internal fun bookmarkChapterUid(id: String?): Int? = chapterUid(id?.split('_', limit = 3)
            ?.takeIf { it.size == 3 }?.get(1))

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
