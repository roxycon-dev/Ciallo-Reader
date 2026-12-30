package com.example.comments

import com.example.source.SharedHttpTransport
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ZonghengCommentProvider internal constructor(
    client: OkHttpClient,
    private val searchHost: HttpUrl,
    private val bookHost: HttpUrl,
    private val readHost: HttpUrl,
    private val forumHost: HttpUrl,
    minimumIntervalMs: Long = 400,
) : NovelCommentProvider {
    constructor() : this(SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://search.zongheng.com/".toHttpUrl(), "https://book.zongheng.com/".toHttpUrl(),
        READ_HOST, "https://forum.zongheng.com/".toHttpUrl())

    override val id = "zongheng"
    override val name = "纵横中文网"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, concurrency = 3)
    private val forumIds = ConcurrentHashMap<String, String>()

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> = commentResult(name) {
        val query = keyword.trim().take(120)
        if (query.isEmpty()) return@commentResult emptyList()
        val url = searchHost.newBuilder().addPathSegments("search/book").addQueryParameter("keyword", query)
            .addQueryParameter("pageNo", "1").addQueryParameter("pageNum", "10").build()
        val request = Request.Builder().url(url)
            .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
            .header("Accept", "application/json").build()
        transport.json(request).getJSONObject("data").getJSONObject("datas").getJSONArray("list")
            .objects().mapNotNull { row ->
                val bookId = row.stringOrNull("bookId")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val title = plainText(row.stringOrNull("name")) ?: return@mapNotNull null
                CommentRemoteBook(id, name, bookId, title, row.stringOrNull("authorName").orEmpty(),
                    row.stringOrNull("coverUrl")?.let(COVER_HOST::resolve)?.toString(),
                    plainText(row.stringOrNull("description")).orEmpty())
            }.distinctBy { it.bookId }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> = commentResult(name) {
        val subject = requireNumericCommentId(bookId, name)
        val url = bookHost.resolve("showchapter/$subject.html")!!
        val document = Jsoup.parse(
            transport.html(Request.Builder().url(url).header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build(), Charsets.UTF_8),
        )
        document.select("a[href*='/chapter/$subject/']").mapNotNull { link ->
            val path = READ_HOST.resolve(link.attr("href"))?.encodedPath ?: return@mapNotNull null
            val match = CHAPTER_PATH.matchEntire(path) ?: return@mapNotNull null
            val chapterId = match.groupValues[2].takeIf { match.groupValues[1] == subject && isNumericCommentId(it) }
                ?: return@mapNotNull null
            val title = link.text().ifBlank { link.attr("title") }.takeIf(String::isNotBlank) ?: return@mapNotNull null
            chapterId to title
        }.distinctBy { it.first }.mapIndexed { index, (chapterId, title) -> CommentRemoteChapter(chapterId, title, index) }
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = commentResult(name) {
        requireNumericCommentId(bookId, name)
        requireNumericCommentId(chapterId, name)
        val codes = commentResult(name) { paragraphCodes(bookId, chapterId) }
        var paragraphs = codes.getOrNull().orEmpty()
        val chapter = commentResult(name) { chapterMetadata(bookId, chapterId) }
        val forumId = forumIds[bookId] ?: commentResult(name) { bookForumId(bookId) }.getOrNull()
        val feed = forumId?.let { commentResult(name) { comments(bookId, chapterId, it, 0, null, null) } }
        val page = feed?.getOrNull()
        if (codes is SourceResult.Error && page == null) codes.commentValue()
        val texts = chapter.getOrNull().orEmpty()
        paragraphs = paragraphs.map { entry ->
            entry.copy(anchorText = texts[entry.anchorId] ?: entry.anchorText)
        }

        val summary = ChapterCommentSummary(id, name, bookId, chapterId,
            chapterCommentCount = page?.let { it.totalCount ?: it.items.size } ?: 0, paragraphSummaries = paragraphs)
        val opaque = paragraphs.filter { it.anchorText == null || it.paragraphIndex == null && it.anchorId !in texts }
        if (forumId == null || opaque.isEmpty()) return@commentResult summary
        val enriched = withContext(Dispatchers.Default) {
            summary.copy(paragraphSummaries = opaque).enrichParagraphs(MAX_QUOTE_LOOKUPS) { entry ->
                val result = commentResult(name) { comments(bookId, chapterId, forumId, 2, entry.anchorId, null) }
                entry.withCommentQuotes(result.getOrNull()?.items.orEmpty())
            }
        }.paragraphSummaries.associateBy { it.anchorId }
        summary.copy(paragraphSummaries = paragraphs.map { enriched[it.anchorId] ?: it })
    }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) = commentResult(name) {
        requireNumericCommentId(bookId, name)
        requireNumericCommentId(chapterId, name)
        val forum = forumId(bookId, chapterId) ?: return@commentResult NovelCommentPage(emptyList())
        comments(bookId, chapterId, forum, 0, null, cursor)
    }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ) = commentResult(name) {
        requireNumericCommentId(bookId, name)
        requireNumericCommentId(chapterId, name)
        val anchor = anchorId ?: paragraphCodes(bookId, chapterId).firstOrNull { it.paragraphIndex == paragraphIndex }?.anchorId
            ?: return@commentResult NovelCommentPage(emptyList())
        val forum = forumId(bookId, chapterId) ?: return@commentResult NovelCommentPage(emptyList())
        comments(bookId, chapterId, forum, 2, anchor, cursor)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = commentResult(name) {
        val subject = requireNumericCommentId(bookId, name)
        val forum = forumIds[subject] ?: bookForumId(subject) ?: return@commentResult NovelCommentPage(emptyList())
        val url = forumHost.newBuilder().addPathSegments("api/forums/postlist")
            .addQueryParameter("forumId", forum)
            .addQueryParameter("forumType", "0")
            .addQueryParameter("callback", "cb")
            .apply { cursor?.takeIf { it.isNotBlank() }?.let { addQueryParameter("mark", it) } }
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
            .header("Referer", "${forumHost}$forum.html")
            .build()
        val data = commentJsonp(transport.html(request, Charsets.UTF_8)).getJSONObject("data")
        val items = data.optJSONArray("ThreadList")?.objects().orEmpty().mapNotNull { row ->
            val threadId = row.stringOrNull("threadId") ?: return@mapNotNull null
            val title = plainText(row.stringOrNull("title"))
            val body = plainText(row.stringOrNull("content"))
            val content = listOfNotNull(title, body).distinct().joinToString("\n").takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val likes = row.count("upvoteNum")
            val replyCount = row.count("postNum")
            NovelCommentItem(
                threadId, row.stringOrNull("nickName").orEmpty(),
                avatarUrl(row.stringOrNull("userImgUrl")), content,
                likes = likes, replyCount = replyCount,
                createdAtText = formatTime(row.stringOrNull("createTime")),
                isHot = row.flag("sticky") || likes >= 20,
                providerId = id, hasReplies = replyCount > 0, canLoadMoreReplies = replyCount > 0,
            )
        }.distinctBy { it.id }
        val next = data.stringOrNull("mark")?.takeIf { it.isNotBlank() && it != cursor && items.isNotEmpty() }
        val total = data.intOrNull("threadNum")?.coerceAtLeast(0)
        NovelCommentPage(items, next != null, next, total)
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = commentResult(name) {
        val subject = requireNumericCommentId(bookId, name)
        val threadId = requireNumericCommentId(commentId, name)
        val postCursor = cursor?.let { requireNumericCommentId(it, name) }.orEmpty()
        val forum = forumId(subject, chapterId.takeIf(::isNumericCommentId))
            ?: return@commentResult NovelCommentReplyPage(emptyList())
        val url = forumHost.newBuilder().addPathSegments("api/forums/details/postList")
            .addQueryParameter("bookId", subject)
            .addQueryParameter("forumId", forum)
            .addQueryParameter("refThreadId", threadId)
            .addQueryParameter("isAllPost", "0")
            .addQueryParameter("sortType", "0")
            .addQueryParameter("postId", postCursor)
            .build()
        val request = Request.Builder().url(url)
            .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
            .header("Accept", "application/json")
            .header("Referer", "${forumHost}$forum/$threadId.html")
            .build()
        val json = transport.json(request, checkServiceCodes = false)
        if (json.intOrNull("status") != 1) return@commentResult NovelCommentReplyPage(emptyList())
        val data = json.optJSONObject("data")
        val items = data?.optJSONArray("postList")?.objects().orEmpty().mapNotNull { row ->
            val id = row.stringOrNull("threadId") ?: return@mapNotNull null
            val content = plainText(row.stringOrNull("content")) ?: return@mapNotNull null
            NovelCommentReply(
                id, row.stringOrNull("nickName").orEmpty(),
                replyToAuthor = row.stringOrNull("beRepliedNickName")?.takeIf { it.isNotBlank() },
                content = content, likes = row.count("upvoteNum"),
                createdAtText = formatTime(row.stringOrNull("createTime")),
            )
        }.distinctBy { it.id }
        val next = data?.stringOrNull("postId")?.takeIf { isNumericCommentId(it) && it != cursor && items.isNotEmpty() }
        NovelCommentReplyPage(items, next)
    }

    private suspend fun forumId(bookId: String, chapterId: String?): String? {
        forumIds[bookId]?.let { return it }
        if (chapterId != null) {
            commentResult(name) { chapterMetadata(bookId, chapterId) }
            forumIds[bookId]?.let { return it }
        }
        commentResult(name) { bookForumId(bookId) }
        return forumIds[bookId]
    }

    private suspend fun bookForumId(bookId: String): String? {
        val url = bookHost.resolve("book/$bookId.html")!!
        val html = transport.html(Request.Builder().url(url).header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build(), Charsets.UTF_8)
        val forumId = DETAIL_FORUM_ID.find(html)?.groupValues?.get(1)?.takeIf(::isNumericCommentId)
            ?: FORUM_ID.find(html)?.groupValues?.get(1)?.takeIf(::isNumericCommentId)
        if (forumId != null) forumIds[bookId] = forumId
        return forumId
    }

    private suspend fun chapterMetadata(bookId: String, chapterId: String): Map<String, String> {
        val url = readHost.resolve("chapter/$bookId/$chapterId.html")!!
        val html = transport.html(Request.Builder().url(url).header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build(), Charsets.UTF_8)
        val doc = Jsoup.parse(html)
        val forumId = doc.selectFirst("[data-forumid]")?.attr("data-forumid")?.takeIf(::isNumericCommentId)
            ?: FORUM_ID.find(html)?.groupValues?.get(1)?.takeIf(::isNumericCommentId)
        if (forumId != null) forumIds[bookId] = forumId
        return buildMap {
            for (node in doc.select("p")) {
                val quote = node.text()
                if (quote.isBlank()) continue
                for (hash in CommentMatcher.paragraphHashVariants(node.wholeText())) put(hash, quote)
                for (hash in CommentMatcher.paragraphHashVariants(quote)) put(hash, quote)
                val code = node.attr("data-pid").ifBlank { node.attr("data-paragraph-code") }
                    .ifBlank { node.attr("data-ref-paragraph-code") }
                if (code.isNotBlank()) put(code, quote)
            }
        }
    }

    private suspend fun paragraphCodes(bookId: String, chapterId: String): List<ParagraphCommentSummary> {
        val url = forumUrl("paragraphCodes", bookId, chapterId).build()
        return jsonp(url, bookId, chapterId).getJSONArray("data").objects().mapNotNull { row ->
            val anchor = row.stringOrNull("refParagraphCode") ?: return@mapNotNull null
            val count = row.count("count").takeIf { it > 0 } ?: return@mapNotNull null
            val index = row.intOrNull("paragraphIndex")?.takeIf { it >= 0 }
            val quote = plainText(row.stringOrNull("refChapterContent") ?: row.stringOrNull("paragraphContent"))
            ParagraphCommentSummary(index, count = count, anchorId = anchor, anchorText = quote)
        }.distinctBy { it.anchorId }
    }

    private suspend fun comments(
        bookId: String, chapterId: String, forumId: String, type: Int, anchorId: String?, cursor: String?,
    ): NovelCommentPage {
        val url = forumUrl("comments", bookId, chapterId).addQueryParameter("forumId", forumId)
            .addQueryParameter("commentsType", type.toString()).apply {
                anchorId?.let { addQueryParameter("refParagraphCode", it) }
                cursor?.let { addQueryParameter("lastThreadId", requireNumericCommentId(it, name)) }
            }.build()
        val data = jsonp(url, bookId, chapterId).getJSONObject("data")
        val items = data.getJSONArray("chapterPost").objects().mapNotNull { row ->
            val threadId = row.stringOrNull("threadId") ?: return@mapNotNull null
            val quote = plainText(row.stringOrNull("refChapterContent"))
            val content = plainText(row.stringOrNull("content")) ?: return@mapNotNull null
            val replyCount = row.count("postNum")
            NovelCommentItem(threadId, row.stringOrNull("nickName").orEmpty(),
                avatarUrl(row.stringOrNull("userImgUrl")), content,
                quoteText = quote, likes = row.count("upvoteNum"), replyCount = replyCount,
                createdAtText = formatTime(row.stringOrNull("createTime")), providerId = id,
                hasReplies = replyCount > 0, canLoadMoreReplies = replyCount > 0,
                paragraphAnchorId = anchorId)
        }.distinctBy { it.id }
        val next = data.stringOrNull("lastThreadId")?.takeIf { isNumericCommentId(it) && it != cursor && items.isNotEmpty() }
        val total = data.intOrNull("total") ?: data.intOrNull("totalCount") ?: data.intOrNull("count")
        return NovelCommentPage(items, next != null, next, total?.coerceAtLeast(0))
    }

    private fun forumUrl(path: String, bookId: String, chapterId: String) = forumHost.newBuilder()
        .addPathSegments("api/forums").addPathSegment(path).addQueryParameter("bookId", bookId)
        .addQueryParameter("chapterId", chapterId).addQueryParameter("fontVersion", "").addQueryParameter("callback", "cb")

    private suspend fun jsonp(url: HttpUrl, bookId: String, chapterId: String): JSONObject {
        val request = Request.Builder().url(url)
            .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
            .header("Referer", "${READ_HOST}chapter/$bookId/$chapterId.html").build()
        return commentJsonp(transport.html(request, Charsets.UTF_8))
    }

    private fun avatarUrl(raw: String?): String? = when {
        raw.isNullOrBlank() -> null
        raw.startsWith("http://") || raw.startsWith("https://") -> raw
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> "https://static.zongheng.com/userimage$raw"
        else -> READ_HOST.resolve(raw)?.toString()
    }

    private fun formatTime(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val epoch = trimmed.takeIf { it.length in 10..13 && it.all(Char::isDigit) }?.toLongOrNull()
        if (epoch != null) {
            val seconds = if (epoch > 100_000_000_000L) epoch / 1_000 else epoch
            if (seconds in 1..253402300799L) {
                return SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(seconds * 1_000))
            }
        }
        if (trimmed.length >= 16 && trimmed[10] == 'T') {
            return "${trimmed.substring(0, 10)} ${trimmed.substring(11, 16)}"
        }
        return trimmed
    }

    private fun plainText(html: String?) = html?.let { Jsoup.parseBodyFragment(it).text() }?.takeIf(String::isNotBlank)

    private companion object {
        val READ_HOST = "https://read.zongheng.com/".toHttpUrl()
        val COVER_HOST = "https://static.zongheng.com/upload/".toHttpUrl()
        val CHAPTER_PATH = Regex("""/chapter/([0-9]+)/([0-9]+)\.html""")
        val DETAIL_FORUM_ID = Regex("""detailForumsInfoBookId["':=\s]+([0-9]+)""")
        val FORUM_ID = Regex("""\bforumId["':=\s]+([0-9]+)""")
        const val MAX_QUOTE_LOOKUPS = 10
    }
}
