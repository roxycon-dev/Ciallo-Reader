package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class IhuabenCommentProvider internal constructor(
    client: OkHttpClient,
    private val searchHost: HttpUrl,
    private val bookHost: HttpUrl,
    minimumIntervalMs: Long = 400,
    private val replyHost: HttpUrl = "https://comment.ihuaben.com/".toHttpUrl(),
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor() : this(
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://so.ihuaben.com/".toHttpUrl(),
        "https://www.ihuaben.com/".toHttpUrl(),
    )

    override val id = "ihuaben"
    override val name = "话本小说"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock, concurrency = 3)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("话本搜索") {
            val query = keyword.trim().take(120)
            if (query.isEmpty()) return@commentResult emptyList()
            val url = searchHost.newBuilder().addPathSegment("search")
                .addQueryParameter("keyword", query).addQueryParameter("page", "1").build()
            val request = Request.Builder().url(url)
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
                .header("Referer", WEB_REFERER).build()
            val document = Jsoup.parse(transport.html(request, Charsets.UTF_8), WEB_REFERER)
            document.select(".searchresult a[href*='/book/'], .booklist li a[href*='/book/']").mapNotNull { link ->
                val bookId = BOOK_ID.find(link.attr("href"))?.groupValues?.get(1)
                    ?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val result = link.closest(".booklist li") ?: link.closest("li") ?: link.closest(".searchresult")
                    ?: return@mapNotNull null
                val title = link.text().ifBlank { link.attr("title") }.ifBlank { link.selectFirst("img")?.attr("alt").orEmpty() }
                if (title.isBlank()) return@mapNotNull null
                val author = result.selectFirst("p.text-muted a, a[href*='/author/'], a[href*='/user/']")?.text().orEmpty()
                val cover = result.selectFirst("img[src]")?.absUrl("src")?.takeIf { it.isNotBlank() }
                    ?.let { if (it.startsWith("//")) "https:$it" else it }
                val intro = result.selectFirst(".intro, .description, .bookintro, .desc")?.text().orEmpty()
                CommentRemoteBook(id, name, bookId, title, author, cover, intro)
            }.distinctBy { it.bookId }
        }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("话本条目") {
            val subjectId = requireNumericCommentId(bookId, name)
            val url = bookHost.resolve("book/$subjectId.html")!!
            val request = Request.Builder().url(url)
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
                .header("Referer", WEB_REFERER).build()
            val document = Jsoup.parse(transport.html(request, Charsets.UTF_8), url.toString())
            val chapters = document.select("a[href]").mapNotNull { link ->
                val chapterId = chapterNumber(subjectId, link.attr("href")) ?: return@mapNotNull null
                val title = link.text().ifBlank { link.attr("title") }.takeIf(String::isNotBlank)
                    ?: return@mapNotNull null
                chapterId to title
            }.distinctBy { it.first }.mapIndexed { index, (chapterId, title) ->
                CommentRemoteChapter(chapterId, title, index)
            }
            chapters.ifEmpty { listOf(CommentRemoteChapter(subjectId, "话本全书评论", 0)) }
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("话本评论摘要") {
            val subjectId = requireNumericCommentId(bookId, name)
            val chapter = chapterNumber(subjectId, chapterId)
            val paragraphs = chapter?.let { commentResult(name) { paragraphIndex(subjectId, it) } }
            val reviews = getBookReviews(subjectId, null)
            val bookPage = reviews.getOrNull()
            if (bookPage == null && paragraphs?.getOrNull() == null) reviews.commentValue()
            ChapterCommentSummary(id, name, subjectId, chapterId,
                paragraphSummaries = paragraphs?.getOrNull().orEmpty(),
                bookReviewCount = bookPage?.let { it.totalCount ?: it.items.size } ?: 0)
        }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("话本全书评论") {
            val subjectId = requireNumericCommentId(bookId, name)
            val page = commentPageNumber(cursor, name)
            val url = bookHost.newBuilder().addPathSegments("book/comment/getFirstComments")
                .addQueryParameter("bookId", subjectId).addQueryParameter("page", page.toString())
                .addQueryParameter("size", PAGE_SIZE.toString()).build()
            val request = Request.Builder().url(url)
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
                .header("Accept", "application/json")
                .header("Referer", "${WEB_REFERER}book/$subjectId.html").build()
            val json = transport.json(request)
            if (json.intOrNull("code") != 0) throw SourceException.ParseError("话本评论接口返回异常")
            val rows = json.getJSONArray("data")
            val items = rows.objects().mapNotNull { toComment(it.optJSONObject("res") ?: it) }.distinctBy { it.id }
            val next = (page + 1).takeIf { rows.length() >= PAGE_SIZE && it < Int.MAX_VALUE }?.toString()
            NovelCommentPage(items, hasMore = next != null, nextCursor = next, totalCount = json.intOrNull("total"))
        }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> = commentResult("话本段评") {
        val subjectId = requireNumericCommentId(bookId, name)
        val chapter = chapterNumber(subjectId, chapterId) ?: throw SourceException.ParseError("话本章节 ID 无效")
        val page = commentPageNumber(cursor, name)
        val anchor = anchorId?.takeIf(String::isNotBlank)
            ?: paragraphIndex(subjectId, chapter).firstOrNull { it.paragraphIndex == paragraphIndex }?.anchorId
            ?: return@commentResult NovelCommentPage(emptyList())
        paragraphFeed(subjectId, chapter, anchor, page).page
    }

    private data class ParagraphFeed(val page: NovelCommentPage, val anchorText: String?)

    private suspend fun paragraphFeed(subjectId: String, chapter: String, anchor: String, page: Int): ParagraphFeed {
        val url = bookHost.newBuilder().addPathSegments("function/cosplay/getCosPlay")
            .addQueryParameter("bookId", subjectId).addQueryParameter("cosPlayIndexId", anchor)
            .addQueryParameter("pageSize", PARAGRAPH_PAGE_SIZE.toString()).addQueryParameter("page", page.toString()).build()
        val paging = transport.json(jsonRequest(url, chapterReferer(subjectId, chapter))).getJSONObject("pageUtil")
        val pageRows = paging.getJSONArray("pageList")
        val rows = pageRows.objects()
        val items = rows.mapNotNull { row ->
            val reply = toReply(row) ?: return@mapNotNull null
            NovelCommentItem(reply.id, reply.author, avatar(row.optJSONObject("marks")?.stringOrNull("picUrl")),
                reply.content, likes = reply.likes, createdAtText = reply.createdAtText, providerId = id,
                paragraphAnchorId = anchor, quoteText = quotedText(row))
        }
        val next = nextPage(paging, page, pageRows.length(), PARAGRAPH_PAGE_SIZE)
        val text = paragraphText(paging) ?: rows.mapNotNull(::paragraphText).maxByOrNull { it.length }
        return ParagraphFeed(NovelCommentPage(items, next != null, next, paging.intOrNull("totalCount") ?: paging.intOrNull("total")), text)
    }

    override suspend fun enrichSummary(summary: ChapterCommentSummary): ChapterCommentSummary =
        withContext(Dispatchers.Default) {
            val chapter = chapterNumber(summary.remoteBookId, summary.remoteChapterId) ?: return@withContext summary
            summary.enrichParagraphs(8) { entry ->
                if (entry.anchorText != null && entry.quotes.isNotEmpty()) return@enrichParagraphs entry
                val anchor = entry.anchorId ?: return@enrichParagraphs entry
                val feed = commentResult(name) { paragraphFeed(summary.remoteBookId, chapter, anchor, 1) }.getOrNull()
                    ?: return@enrichParagraphs entry
                entry.copy(anchorText = feed.anchorText ?: entry.anchorText).withCommentQuotes(feed.page.items)
            }
        }

    private fun quotedText(row: JSONObject): String? =
        row.stringOrNull("quoteContent") ?: row.stringOrNull("quoteText") ?: row.optJSONObject("marks")?.stringOrNull("quoteContent")

    private fun paragraphText(row: JSONObject): String? =
        row.stringOrNull("paragraphContent") ?: row.stringOrNull("paragraphText")
            ?: row.optJSONObject("marks")?.stringOrNull("paragraphContent")

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("话本回复") {
        if (paragraphAnchorId != null) return@commentResult NovelCommentReplyPage(emptyList())
        val subjectId = requireNumericCommentId(bookId, name)
        val topic = requireNumericCommentId(commentId, name)
        val page = commentPageNumber(cursor, name)
        val url = replyHost.newBuilder().addPathSegments("reply/list").addQueryParameter("topicId", topic)
            .addQueryParameter("page", page.toString()).addQueryParameter("callback", "cb").build()
        val request = Request.Builder().url(url)
            .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
            .header("Referer", "${WEB_REFERER}book/$subjectId.html").build()
        val paging = commentJsonp(transport.html(request, Charsets.UTF_8)).getJSONObject("pageUtil")
        val rows = paging.getJSONArray("pageList")
        NovelCommentReplyPage(rows.objects().mapNotNull(::toReply), nextPage(paging, page, rows.length(), PAGE_SIZE))
    }

    private fun chapterNumber(bookId: String, chapterId: String): String? {
        if (isNumericCommentId(chapterId)) return chapterId.takeUnless { it == bookId }
        val url = bookHost.resolve(chapterId) ?: return null
        if (url.host != bookHost.host) return null
        val match = CHAPTER_ID.matchEntire(url.encodedPath) ?: return null
        return match.groupValues[2].takeIf { match.groupValues[1] == bookId && it != bookId && isNumericCommentId(it) }
    }

    private suspend fun paragraphIndex(bookId: String, chapterId: String): List<ParagraphCommentSummary> {
        val url = bookHost.newBuilder().addPathSegments("function/cosplay/getIndexs")
            .addQueryParameter("bookId", bookId).addQueryParameter("chapterId", chapterId).build()
        val map = transport.json(jsonRequest(url, chapterReferer(bookId, chapterId))).getJSONObject("map")
        // Sparse responses can omit the opening paragraphs. Preserve the supplied body indices.
        return map.keys().asSequence().mapNotNull { key ->
            val index = key.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val row = map.optJSONObject(key) ?: return@mapNotNull null
            val anchor = row.stringOrNull("id") ?: return@mapNotNull null
            val count = row.count("count").takeIf { it > 0 } ?: return@mapNotNull null
            val preview = row.stringOrNull("prominentCosplay")
                ?: row.optJSONObject("prominentCosplay")?.stringOrNull("content")
                ?: row.optJSONArray("prominentCosplay")?.optJSONObject(0)?.stringOrNull("content")
            ParagraphCommentSummary(index, count = count, anchorId = anchor, hotPreview = preview,
                anchorText = paragraphText(row))
        }.sortedBy { it.paragraphIndex }.toList()
    }

    private fun chapterReferer(bookId: String, chapterId: String) = "${WEB_REFERER}book/$bookId/$chapterId.html"

    private fun jsonRequest(url: HttpUrl, referer: String) = Request.Builder().url(url)
        .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
        .header("Accept", "application/json").header("Referer", referer).build()

    private fun nextPage(paging: JSONObject, page: Int, rowCount: Int, pageSize: Int): String? {
        val pages = paging.intOrNull("totalPageNum") ?: paging.intOrNull("totalPage") ?: paging.intOrNull("pageCount")
        val total = paging.intOrNull("totalCount") ?: paging.intOrNull("total")
        val more = when {
            paging.has("hasNextPage") -> paging.flag("hasNextPage")
            paging.has("hasMore") -> paging.flag("hasMore")
            pages != null -> page < pages
            total != null -> page.toLong() * pageSize < total
            else -> rowCount >= pageSize
        }
        val next = paging.intOrNull("nextPageNum")?.takeIf { it > page } ?: page + 1
        return next.toString().takeIf { more && rowCount > 0 }
    }

    private fun formatTime(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val epoch = trimmed.takeIf { it.length in 10..13 && it.all(Char::isDigit) }?.toLongOrNull()
        if (epoch != null && epoch >= 100_000_000L) {
            val seconds = if (epoch > 100_000_000_000L) epoch / 1_000 else epoch
            if (seconds in 1..253402300799L) {
                return SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(seconds * 1_000))
            }
        }
        return trimmed
    }

    private fun toReply(row: JSONObject): NovelCommentReply? {
        val replyId = row.stringOrNull("id") ?: row.stringOrNull("replyId") ?: return null
        val marks = row.optJSONObject("marks")
        val content = row.stringOrNull("content") ?: marks?.stringOrNull("content") ?: return null
        return NovelCommentReply(replyId, marks?.stringOrNull("nickName").orEmpty(), content = content,
            likes = row.intOrNull("likeCount")?.coerceAtLeast(0) ?: marks?.count("likeCount") ?: 0,
            createdAtText = formatTime(marks?.stringOrNull("createTimeFull") ?: row.stringOrNull("createTime")))
    }

    private fun avatar(path: String?) = path?.let(AVATAR_HOST::resolve)?.toString()

    private fun toComment(row: JSONObject): NovelCommentItem? {
        val commentId = row.stringOrNull("id") ?: return null
        val content = row.stringOrNull("content") ?: return null
        val avatar = avatar(row.stringOrNull("picUrl"))
        val likes = row.count("likeCount")
        val replyCount = row.count("commentCount")
        return NovelCommentItem(
            commentId, row.stringOrNull("nickname").orEmpty(), avatar, content, likes = likes,
            replyCount = replyCount, createdAtText = formatTime(row.stringOrNull("createTime")),
            isHot = row.optBoolean("top") || likes >= 20, providerId = id,
            canLoadMoreReplies = replyCount > 0, hasReplies = replyCount > 0,
        )
    }

    private companion object {
        const val PAGE_SIZE = 20
        const val PARAGRAPH_PAGE_SIZE = 50
        const val WEB_REFERER = "https://www.ihuaben.com/"
        val AVATAR_HOST = "https://piccn.ihuaben.com/".toHttpUrl()
        val BOOK_ID = Regex("""/book/([0-9]+)\.html(?:[?#]|$)""")
        val CHAPTER_ID = Regex("""/book/([0-9]+)/([0-9]+)\.html""")
    }
}
