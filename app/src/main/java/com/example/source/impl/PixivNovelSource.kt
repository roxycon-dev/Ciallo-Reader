package com.example.source.impl

import android.content.Context
import com.example.comments.ChapterCommentSummary
import com.example.comments.CommentHttp
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.commentPageNumber
import com.example.comments.commentResult
import com.example.comments.flag
import com.example.comments.intOrNull
import com.example.comments.objects
import com.example.comments.stringOrNull
import com.example.data.readImportBytes
import com.example.discover.*
import com.example.i18n.tr
import com.example.source.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLEncoder

internal class PixivNovelSource(
    context: Context? = null,
    private val api: suspend (String) -> JSONObject = PixivApi::getJson,
    private val html: suspend (String) -> String = PixivApi::novelHtml,
    private val commentHost: HttpUrl = "https://www.pixiv.net/".toHttpUrl(),
    commentClient: () -> OkHttpClient = PixivAuth::httpClient,
) : ComicSource, UpdatableNovelSource {
    private val account = PixivSource(context)
    override val id = "pixiv_novel"
    override val name = "Pixiv 小说"
    override val supportsNovelComments = true
    private val commentTransport by lazy { CommentHttp(commentClient(), name) }
    override val capabilities = SourceCapabilities(searchRequiresLogin = true, downloadRequiresLogin = true,
        supportEbook = true, supportOnlineText = true)
    override val supportsInlineArtwork = true
    override val loginUsesBearerToken = true
    override suspend fun login(credential: LoginCredential) = account.login(credential)
    override suspend fun logout() = account.logout()
    override suspend fun isLoggedIn() = account.isLoggedIn()
    override suspend fun getAuthenticationState() = account.getAuthenticationState()
    override suspend fun getCoverHeaders(url: String) = pixivImageHeaders(url)
    override fun peekCoverRequest(url: String) = CoverRequest(url, pixivImageHeaders(url))

    private val number = Regex("[1-9][0-9]{0,19}")
    private fun checked(value: String) = value.takeIf(number::matches)
        ?: throw SourceException.ParseError("Pixiv 小说编号无效")

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        getBookReviews(bookId, null).map { page ->
            ChapterCommentSummary(id, name, bookId, chapterId, bookReviewCount = page.totalCount ?: page.items.size)
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> =
        SourceResult.Success(NovelCommentPage(emptyList()))

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("Pixiv 小说评论") {
            val novelId = checked(bookId)
            val offset = if (cursor == null) 0 else cursor.toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE - 20 }
                ?: throw SourceException.ParseError("Pixiv 小说评论分页无效")
            val url = commentHost.newBuilder().addPathSegments("ajax/novels/comments/roots")
                .addQueryParameter("novel_id", novelId).addQueryParameter("offset", offset.toString())
                .addQueryParameter("limit", "20").addQueryParameter("lang", "zh").build()
            val body = commentBody(url, novelId)
            val rows = body.getJSONArray("comments")
            val items = rows.objects().mapNotNull { row ->
                if (row.flag("deleted") || row.flag("isDeleted")) return@mapNotNull null
                val commentId = row.stringOrNull("id") ?: return@mapNotNull null
                val content = row.stringOrNull("comment")?.trim() ?: return@mapNotNull null
                NovelCommentItem(commentId, row.stringOrNull("userName").orEmpty(), row.stringOrNull("img"),
                    content, createdAtText = row.stringOrNull("commentDate"), providerId = id,
                    canLoadMoreReplies = row.flag("hasReplies"), hasReplies = row.flag("hasReplies"))
            }.distinctBy { it.id }
            val next = (offset + rows.length()).toString().takeIf { rows.length() > 0 && body.flag("hasNext") }
            NovelCommentPage(items, next != null, next, body.intOrNull("totalCount")?.coerceAtLeast(items.size))
        }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("Pixiv 小说回复") {
        val novelId = checked(bookId)
        val page = commentPageNumber(cursor, name)
        val url = commentHost.newBuilder().addPathSegments("ajax/novels/comments/replies")
            .addQueryParameter("comment_id", checked(commentId)).addQueryParameter("page", page.toString())
            .addQueryParameter("lang", "zh").build()
        val body = commentBody(url, novelId)
        val replies = body.getJSONArray("comments").objects().mapNotNull { row ->
            if (row.flag("deleted") || row.flag("isDeleted")) return@mapNotNull null
            val replyId = row.stringOrNull("id") ?: return@mapNotNull null
            val content = row.stringOrNull("comment")?.trim() ?: return@mapNotNull null
            NovelCommentReply(replyId, row.stringOrNull("userName").orEmpty(), row.stringOrNull("replyToUserName"),
                content, createdAtText = row.stringOrNull("commentDate"))
        }.distinctBy { it.id }
        NovelCommentReplyPage(replies, (page + 1).toString().takeIf { body.flag("hasNext") })
    }

    private suspend fun commentBody(url: HttpUrl, novelId: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("Referer", getShareUrl(novelId))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36").build()
        val result = commentTransport.json(request)
        if (result.optBoolean("error", true)) throw SourceException.ParseError("Pixiv 小说评论暂时不可用")
        return result.getJSONObject("body")
    }

    private suspend fun <T> request(block: suspend () -> T): SourceResult<T> = withContext(Dispatchers.IO) {
        val session = PixivStateStore.snapshot()
        try {
            val value = block()
            if (PixivStateStore.snapshot() != session) throw SourceException.ParseError("Pixiv 账号已切换，请重试")
            SourceResult.Success(value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 小说数据加载失败", e))
        }
    }

    private fun book(item: JSONObject): SearchBook {
        val key = checked(item.optString("id"))
        val cover = item.optJSONObject("image_urls")
        val synopsis = Jsoup.parse(item.optString("caption")).text()
        return SearchBook(key, id, item.getString("title"), item.optJSONObject("user")?.optString("name").orEmpty(),
            cover = listOf("large", "medium", "square_medium").firstNotNullOfOrNull { safePixivMediaUrl(cover?.pixivText(it)) },
            description = synopsis, novelInfo = NovelInfo(synopsis = synopsis, updatedAt = item.pixivText("create_date"),
                wordCount = item.pixivText("text_length")))
    }

    private fun novels(root: JSONObject): List<JSONObject> {
        val array = root.getJSONArray("novels")
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private suspend fun detail(key: String) = api("/v2/novel/detail?novel_id=" + checked(key))
        .getJSONObject("novel").also { require(it.optString("id") == key) }

    override suspend fun search(keyword: String) = request {
        val word = keyword.trim()
        val direct = Regex("""https://www\.pixiv\.net/(?:\w+/)?novel/show\.php\?id=(\d+)""").matchEntire(word)
        if (direct != null) listOf(book(detail(direct.groupValues[1])))
        else novels(api("/v1/search/novel?filter=for_android&search_target=partial_match_for_tags&sort=date_desc&word=" +
            URLEncoder.encode(word, "UTF-8"))).map(::book)
    }

    override suspend fun getDetail(bookId: String) = request { book(detail(bookId)) }
    override suspend fun refreshNovelDetail(bookId: String) = getDetail(bookId)
    override suspend fun getShareUrl(bookId: String) = "https://www.pixiv.net/novel/show.php?id=" + checked(bookId)
    override suspend fun getDownloadInfo(bookId: String) = request {
        DownloadInfo(getShareUrl(bookId) + "#ciallo-pixiv-novel", "$bookId.epub")
    }

    private fun cursor(raw: String?, path: String, parameter: String, expected: String): String? {
        if (raw == null) return null
        val url = PixivApi.safeNextUrl(raw)?.toHttpUrl()
        if (url == null || url.encodedPath != path || url.queryParameterValues(parameter) != listOf(expected))
            throw SourceException.ParseError("Pixiv 小说分页地址无效")
        return url.toString()
    }

    override suspend fun getChapters(bookId: String) = request {
        val item = detail(bookId)
        val series = item.optJSONObject("series")?.pixivText("id")?.takeIf(number::matches)
        if (series == null) return@request listOf(ComicChapter(bookId, item.getString("title")))
        val path = "/v2/novel/series"
        var next: String? = "$path?series_id=$series"
        val seen = mutableSetOf<String>()
        val chapters = linkedMapOf<String, ComicChapter>()
        while (next != null) {
            require(seen.size < 500 && seen.add(next)) { "Pixiv 小说目录分页异常" }
            val page = api(next)
            for (work in novels(page)) {
                val key = checked(work.optString("id"))
                chapters.putIfAbsent(key, ComicChapter(key, work.getString("title"), order = chapters.size.toFloat()))
            }
            next = cursor(page.pixivText("next_url"), path, "series_id", series)
        }
        require(bookId in chapters)
        chapters.values.toList()
    }

    override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(DiscoverCatalog(
        feeds = listOf(DiscoverFeed("day", "日榜"), DiscoverFeed("week", "周榜"), DiscoverFeed("month", "月榜")),
        declared = true))

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
        if (!isLoggedIn()) return SourceResult.Success(
            DiscoverPage(supported = false, notice = tr("该源需要登录：请在书源管理中登录"))
        )
        return request {
            val mode = query.feedId?.takeIf { it in setOf("day", "week", "month") } ?: "day"
            val path = "/v1/novel/ranking"
            val url = cursor(query.cursor, path, "mode", mode) ?: "$path?mode=$mode&filter=for_ios"
            val page = api(url)
            val next = cursor(page.pixivText("next_url"), path, "mode", mode)
            DiscoverPage(novels(page).mapIndexed { index, work ->
                DiscoverEntry(book(work), native = true, nativeOrder = query.offset + index)
            }, hasMore = next != null, nextCursor = next, native = true)
        }
    }

    override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
    override suspend fun getChapterText(chapterId: String) = getChapterContent(chapterId).map { it.text }
    override suspend fun getChapterContent(chapterId: String) = request {
        val script = Jsoup.parse(html(checked(chapterId))).select("script").map { it.data() }
            .firstOrNull { it.contains("Object.defineProperty") && it.contains("pixiv") }
            ?: throw SourceException.ParseError("Pixiv 未返回可读正文")
        val start = Regex("""\bvalue\s*:\s*(?=\{)""").find(script)?.range?.last
            ?: throw SourceException.ParseError("Pixiv 小说格式异常")
        // Read the embedded object as data only. Pixiv emits trailing commas,
        // including in nested maps, which Android's JSONTokener rejects.
        val novel = JSONObject(jsonObject(script, start + 1)).getJSONObject("novel")
        val blocks = mutableListOf<NovelChapterBlock>()
        fun text(value: String) { blocks.addAll(novelTextBlocks(value)) }
        val raw = novel.getString("text")
        var pos = 0
        for (match in Regex("""\[(newpage|chapter|uploadedimage|pixivimage)(?::([^\]\r\n]*))?]""").findAll(raw)) {
            text(raw.substring(pos, match.range.first))
            val key = match.groupValues[2].trim()
            when (match.groupValues[1]) {
                "chapter" -> blocks += NovelChapterBlock(text = key, isHeading = true)
                "newpage" -> Unit
                else -> {
                    val urls = if (match.groupValues[1] == "uploadedimage")
                        novel.optJSONObject("images")?.optJSONObject(key)?.optJSONObject("urls")
                    else novel.optJSONObject("illusts")?.let { it.optJSONObject(key) ?: it.optJSONObject(key.substringBefore('-')) }
                        ?.optJSONObject("illust")?.optJSONObject("images")
                    val url = listOf("1200x1200", "large", "original", "medium", "480mw", "240mw", "small", "url")
                        .firstNotNullOfOrNull { safePixivMediaUrl(urls?.pixivText(it)) }
                    if (url != null) blocks += NovelChapterBlock(imageUrl = url, headers = pixivImageHeaders(url))
                    else text(match.value)
                }
            }
            pos = match.range.last + 1
        }
        text(raw.substring(pos))
        if (blocks.isEmpty()) throw SourceException.ParseError("Pixiv 小说正文为空")
        NovelChapterContent(blocks.map { it.text }.filter(String::isNotBlank).joinToString("\n\n"), blocks)
    }

    private fun jsonObject(script: String, start: Int): String {
        val out = StringBuilder()
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until script.length) {
            val ch = script[i]
            if (quoted) {
                if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> depth++
                '}', ']' -> {
                    while (out.lastOrNull()?.isWhitespace() == true) out.setLength(out.length - 1)
                    if (out.lastOrNull() == ',') out.setLength(out.length - 1)
                    if (--depth == 0) return out.append(ch).toString()
                }
            }
            out.append(ch)
        }
        throw SourceException.ParseError("Pixiv 小说数据不完整")
    }

    internal suspend fun image(url: String): ByteArray {
        val builder = Request.Builder().url(requireNotNull(safePixivMediaUrl(url)))
        pixivImageHeaders(url).forEach { (key, value) -> builder.header(key, value) }
        return PixivAuth.httpClient().newCall(builder.build()).executeCancellable().use {
            if (!it.isSuccessful) throw SourceException.NetworkError("Pixiv 插图下载失败 HTTP " + it.code)
            requireNotNull(it.body).byteStream().use { stream -> stream.readImportBytes(16 * 1024 * 1024) }
        }
    }
}
