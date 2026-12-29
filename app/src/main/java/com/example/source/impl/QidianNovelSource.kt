package com.example.source.impl

import android.content.Context
import com.example.comments.CommentSecretStore
import com.example.comments.QidianCommentProvider
import com.example.i18n.tr
import com.example.source.ComicChapter
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document

internal class QidianNovelSource(context: Context, client: OkHttpClient? = null) : PublisherNovelSource(
    context, "qidian", "起点中文网", "https://m.qidian.com/".toHttpUrl(), client = client
) {
    override val supportsNovelComments = true
    private val comments by lazy {
        val secrets = CommentSecretStore(context)
        val cookies: suspend () -> String? = { secrets.readCookies(id) }
        if (client == null) QidianCommentProvider(cookies)
        else QidianCommentProvider(client, home, readCookies = cookies)
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) =
        comments.getChapterCommentSummary(bookId, chapterId.substringAfterLast('/'))

    override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
        comments.getParagraphComments(bookId, chapterId.substringAfterLast('/'), paragraphIndex, anchorId, cursor)

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
        comments.getChapterComments(bookId, chapterId.substringAfterLast('/'), cursor)

    override suspend fun getBookReviews(bookId: String, cursor: String?) = comments.getBookReviews(bookId, cursor)

    private val notice = "仅显示可免费阅读的公开章节。"
    private val detailPath = Regex("/(?:book|info)/([0-9]{1,20})(?:/catalog)?/?")
    private val chapterPath = Regex("/chapter/([0-9]{1,20})/(?:[0-9]+|catalog)/?")
    private fun bookUrl(id: String) = home.resolve("book/${numericId(id)}/")!!
    private fun chapterUrl(bookId: String, chapterId: String) = home.resolve("chapter/$bookId/$chapterId/")!!
    override suspend fun getShareUrl(bookId: String) = bookUrl(bookId).toString()

    private fun Document.pageData(): JSONObject {
        val data = selectFirst("script#vite-plugin-ssr_pageContext")?.data()
            ?: error(tr("起点未返回可用的页面数据"))
        return SourceResponse.jsonObject(data).getJSONObject("pageContext")
            .getJSONObject("pageProps").getJSONObject("pageData")
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    override suspend fun search(keyword: String) = result {
        val query = keyword.trim()
        if (query.isEmpty()) return@result emptyList<SearchBook>()
        val direct = query.toHttpUrlOrNull()?.takeIf {
            it.host in setOf("m.qidian.com", "www.qidian.com", "book.qidian.com", "qidian.com") &&
                it.username.isEmpty() && it.password.isEmpty()
        }?.encodedPath?.let { detailPath.matchEntire(it) ?: chapterPath.matchEntire(it) }
        if (direct != null) return@result listOf(detail(direct.groupValues[1]))
        val url = home.newBuilder().addPathSegments("search/").addQueryParameter("kw", query).build()
        val data = page(url).pageData()
        data.getJSONObject("bookInfo").getJSONArray("records").objects().mapNotNull { record ->
            val title = record.optString("bName").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val bookId = record.optString("bid").takeIf(String::isNotBlank) ?: return@mapNotNull null
            book(numericId(bookId), title, record.optString("bAuth"), record.optString("imgUrl"),
                NovelInfo(synopsis = record.optString("desc").trim(), status = record.optString("state"),
                    category = record.optString("subCateName"), wordCount = record.optString("cnt"), notice = notice))
        }.distinctBy { it.id }
    }

    override suspend fun getDetail(bookId: String) = result { detail(bookId) }

    private suspend fun detail(bookId: String): SearchBook {
        val doc = page(bookUrl(bookId))
        val info = doc.pageData().getJSONObject("bookInfo")
        return book(bookId, doc.meta("og:novel:book_name"), doc.meta("og:novel:author"), doc.meta("og:image"),
            NovelInfo(synopsis = doc.meta("og:description"), status = doc.meta("og:novel:status"),
                category = doc.meta("og:novel:category"), wordCount = info.optString("showWordsCnt"),
                updatedAt = doc.meta("og:novel:update_time"),
                notice = notice))
    }

    override suspend fun getChapters(bookId: String) = result {
        val url = bookUrl(bookId).newBuilder().addPathSegment("catalog").addPathSegment("").build()
        val data = page(url).pageData()
        require(data.getString("bookId") == bookId) { tr("起点目录与作品不匹配") }
        val chapters = data.getJSONArray("vs").objects().flatMap { volume ->
            val title = volume.optString("vN").takeIf(String::isNotBlank)
            volume.getJSONArray("cs").objects().map { chapter ->
                val chapterId = numericId(chapter.getString("id"))
                val external = chapter.getInt("sS") != 1
                ComicChapter("$bookId/$chapterId", chapter.getString("cN"), volume = title,
                    external = external)
            }
        }.distinctBy { it.id }
        require(chapters.size == data.getInt("chapterTotalCnt")) { tr("起点返回的目录不完整，请稍后重试") }
        chapters.filterNot { it.external }.mapIndexed { index, chapter -> chapter.copy(order = index.toFloat()) }
    }

    override suspend fun getChapterText(chapterId: String) = result {
        val (book, chapter) = chapterParts(chapterId)
        val doc = page(chapterUrl(book, chapter))
        val data = doc.pageData().getJSONObject("chapterInfo")
        require(data.getString("chapterId") == chapter) { tr("起点正文与所选章节不匹配") }
        require(data.getInt("price") == 0) { tr("此章非公开免费正文") }
        paragraphs(doc.getElementById("c-$chapter"))
    }
}
