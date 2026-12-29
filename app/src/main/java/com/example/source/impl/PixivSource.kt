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
import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEngine
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverNativeCategory
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.i18n.tr
import com.example.source.AuthenticationState
import com.example.source.ComicChapter
import com.example.source.ComicInfo
import com.example.source.ComicSource
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.executeCancellable
import com.example.source.readSourceText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

internal const val PIXIV_SOURCE_ID = "pixiv"
internal const val PIXIV_REFERER = "https://app-api.pixiv.net/"
internal const val PIXIV_IMAGE_UA = "PixivIOSApp/5.8.0"
private const val PIXIV_USER_PREFIX = "pixiv-user:"
private const val PIXIV_TAG_PREFIX = "px:tag:"
private val PIXIV_ID_RE = Regex("\\d{1,20}")

internal fun isPixivArtistBook(book: SearchBook): Boolean =
    book.sourceId == PIXIV_SOURCE_ID && book.id.startsWith(PIXIV_USER_PREFIX)

internal fun pixivArtistUserId(book: SearchBook): String? =
    if (!isPixivArtistBook(book)) null
    else book.id.removePrefix(PIXIV_USER_PREFIX).takeIf { PIXIV_ID_RE.matches(it) }

/** Pixiv images need a referer; pximg hosts also expect the mobile Pixiv UA. */
internal fun pixivImageHeaders(url: String): Map<String, String> {
    val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase().orEmpty()
    val owned = host == "pximg.net" || host.endsWith(".pximg.net")
    return if (owned) mapOf("Referer" to PIXIV_REFERER, "User-Agent" to PIXIV_IMAGE_UA)
    else mapOf("Referer" to PIXIV_REFERER)
}

internal object PixivParser {
    fun userAvatar(user: JSONObject?): String {
        val images = user?.optJSONObject("profile_image_urls") ?: return ""
        return listOf("px_170x170", "medium", "px_50x50", "px_16x16").firstNotNullOfOrNull { key ->
            images.optString(key).trim().takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }.orEmpty()
    }

    private fun plainCaption(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val plain = if ('<' in text || '&' in text) {
            runCatching { org.jsoup.Jsoup.parse(text).text() }.getOrDefault(text)
        } else text
        return plain.trim().takeIf { it.isNotBlank() }
    }

    fun tagLabel(tag: JSONObject): String {
        val name = tag.optString("name").trim()
        val translated = tag.optString("translated_name").trim().takeIf { it.isNotBlank() && it != "null" && it != name }
        return when {
            name.isBlank() -> translated.orEmpty()
            translated.isNullOrBlank() -> name
            else -> "$translated：$name"
        }
    }

    fun tags(illust: JSONObject): List<String> {
        val array = illust.optJSONArray("tags") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(::tagLabel)?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    private fun pickImage(imageUrls: JSONObject?): String? {
        if (imageUrls == null) return null
        return listOf("original", "large", "medium", "square_medium").firstNotNullOfOrNull { key ->
            imageUrls.optString(key).trim().takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }
    }

    fun pageUrls(illust: JSONObject): List<String> {
        if (illust.optString("type") == "ugoira") {
            // Ugoira frames live in a zip archive; use the animated work's still preview for the reader.
            return listOfNotNull(pickImage(illust.optJSONObject("image_urls")))
        }
        val urls = ArrayList<String>()
        val pages = illust.optJSONArray("meta_pages")
        if (pages != null) {
            for (index in 0 until pages.length()) {
                val imageUrls = pages.optJSONObject(index)?.optJSONObject("image_urls") ?: continue
                pickImage(imageUrls)?.let(urls::add)
            }
        }
        if (urls.isEmpty()) {
            val single = illust.optJSONObject("meta_single_page")?.optString("original_image_url")
                ?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            if (single != null) urls.add(single)
        }
        if (urls.isEmpty()) pickImage(illust.optJSONObject("image_urls"))?.let(urls::add)
        return urls
    }

    fun followed(container: JSONObject, user: JSONObject?): Boolean? = when {
        user?.has("is_followed") == true -> user.optBoolean("is_followed")
        container.has("is_followed") -> container.optBoolean("is_followed")
        else -> null
    }

    private fun formatLabel(illust: JSONObject): String = when (illust.optString("type")) {
        "manga" -> tr("漫画")
        "ugoira" -> tr("动图")
        else -> tr("插画")
    }

    fun searchBook(illust: JSONObject): SearchBook? {
        val id = illust.optString("id").trim().takeIf { PIXIV_ID_RE.matches(it) } ?: return null
        val user = illust.optJSONObject("user")
        val uid = user?.optString("id")?.trim()?.takeIf { PIXIV_ID_RE.matches(it) }
        val author = user?.optString("name")?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: tr("未知画师")
        val imageUrls = illust.optJSONObject("image_urls")
        val cover = listOfNotNull(
            imageUrls?.optString("large"),
            imageUrls?.optString("medium"),
            imageUrls?.optString("square_medium"),
            illust.optJSONArray("meta_pages")?.optJSONObject(0)?.optJSONObject("image_urls")?.optString("large"),
            illust.optJSONObject("meta_single_page")?.optString("original_image_url"),
        ).map { it.trim() }.firstOrNull { it.startsWith("https://") || it.startsWith("http://") }
        val info = ComicInfo(
            artists = listOf(if (uid != null) "$author（ID: $uid）" else author),
            tags = tags(illust),
            originalLanguage = "ja",
            updatedAt = illust.optString("create_date").trim().takeIf { it.isNotBlank() && it != "null" },
        )
        return SearchBook(
            id = id,
            sourceId = PIXIV_SOURCE_ID,
            title = illust.optString("title").trim().ifBlank { tr("未命名作品") },
            author = author,
            cover = cover,
            description = plainCaption(illust.optString("caption")),
            format = formatLabel(illust),
            comicId = id,
            comicInfo = info,
            authorId = uid,
            authorFollowed = followed(illust, user),
        )
    }

    /** Typed metadata for the new UI; does not change the legacy SearchBook wire contract. */
    fun work(illust: JSONObject, existingBook: SearchBook? = null, includeMedia: Boolean = true): PixivWork? {
        val baseBook = existingBook ?: searchBook(illust) ?: return null
        val type = illust.pixivText("type").orEmpty()
        // Unknown age flags fail closed; explicit R-18/R-18G flags stay flagged for caller policy.
        val xRestrict = illust.pixivNonNegativeInt("x_restrict")
        val ageUnknown = xRestrict == null
        val restricted = xRestrict != 0
        val cover = safePixivMediaUrl(baseBook.cover).takeUnless { ageUnknown }
        val imagePages = if (ageUnknown || !includeMedia) emptyList() else typedImagePages(illust, type)
        val rawTags = illust.optJSONArray("tags")
        val tags = (0 until (rawTags?.length() ?: 0)).mapNotNull { i ->
            val item = rawTags?.optJSONObject(i) ?: return@mapNotNull null
            val name = item.pixivText("name") ?: return@mapNotNull null
            PixivTag(name, item.pixivText("translated_name")?.takeIf { it != name })
        }.distinctBy(PixivTag::name)
        return PixivWork(
            book = baseBook.copy(cover = cover, authorFollowed = null),
            width = illust.pixivNonNegativeInt("width")?.takeIf { it > 0 },
            height = illust.pixivNonNegativeInt("height")?.takeIf { it > 0 },
            pageCount = illust.pixivNonNegativeInt("page_count")?.takeIf { it > 0 }
                ?: (illust.optJSONArray("meta_pages")?.length() ?: imagePages.size).coerceAtLeast(1),
            type = type,
            bookmarks = illust.pixivNonNegativeInt("total_bookmarks"),
            views = illust.pixivNonNegativeInt("total_view"),
            bookmarked = illust.pixivBoolean("is_bookmarked").takeUnless { ageUnknown },
            isAi = illust.pixivNonNegativeInt("illust_ai_type") == 2,
            restricted = restricted,
            tags = tags,
            imagePages = imagePages,
            artistAvatar = safePixivMediaUrl(illust.optJSONObject("user")?.let(::userAvatar)),
        )
    }

    private fun previewImage(images: JSONObject?): String? =
        listOf("large", "medium", "square_medium").firstNotNullOfOrNull { key ->
            safePixivMediaUrl(images?.pixivText(key))
        }

    private fun typedImagePages(illust: JSONObject, type: String): List<PixivImagePage> {
        val images = illust.optJSONObject("image_urls")
        if (type == "ugoira") {
            // No established archive transport on this source: keep the legitimate still preview.
            return listOfNotNull(previewImage(images)?.let { PixivImagePage(it, null) })
        }
        val pages = illust.optJSONArray("meta_pages")
        if (pages != null && pages.length() > 0) {
            // Preserve the service's page positions, including the absence of a deliverable URL.
            return (0 until pages.length().coerceAtMost(500)).map { index ->
                val page = pages.optJSONObject(index)?.optJSONObject("image_urls")
                PixivImagePage(previewImage(page), safePixivMediaUrl(page?.pixivText("original")))
            }
        }
        val preview = previewImage(images)
        val original = safePixivMediaUrl(illust.optJSONObject("meta_single_page")?.pixivText("original_image_url"))
            ?: safePixivMediaUrl(images?.pixivText("original"))
        return if (preview != null || original != null) listOf(PixivImagePage(preview, original)) else emptyList()
    }

    fun artistProfile(root: JSONObject, allowRestricted: Boolean = true): PixivArtistProfile? {
        val user = root.optJSONObject("user") ?: return null
        val id = user.pixivText("id")?.takeIf { PIXIV_ID_RE.matches(it) } ?: return null
        val profile = root.optJSONObject("profile")
        val previewCovers = ArrayList<String>(3)
        val previewIllustIds = ArrayList<String>(3)
        val previewIllusts = root.optJSONArray("illusts")
        if (previewIllusts != null) {
            for (i in 0 until previewIllusts.length()) {
                if (previewCovers.size >= 3) break
                val item = previewIllusts.optJSONObject(i) ?: continue
                val xRestrict = item.pixivNonNegativeInt("x_restrict")
                if (xRestrict == null || (!allowRestricted && xRestrict != 0)) continue
                val images = item.optJSONObject("image_urls")
                val url = safePixivMediaUrl(images?.pixivText("square_medium"))
                    ?: safePixivMediaUrl(images?.pixivText("medium"))
                if (url != null) {
                    previewCovers += url
                    previewIllustIds += item.pixivText("id")?.takeIf { PIXIV_ID_RE.matches(it) }.orEmpty()
                }
            }
        }
        return PixivArtistProfile(
            id = id,
            name = user.pixivText("name") ?: "${tr("画师")} $id",
            avatar = safePixivMediaUrl(userAvatar(user)),
            comment = plainCaption(user.pixivText("comment")),
            following = user.pixivBoolean("is_followed") ?: root.pixivBoolean("is_followed"),
            totalIllusts = profile?.pixivNonNegativeInt("total_illusts"),
            totalManga = profile?.pixivNonNegativeInt("total_manga"),
            totalFollowers = profile?.pixivNonNegativeInt("total_followers"),
            bannerUrl = safePixivMediaUrl(profile?.pixivText("background_image_url")),
            previewCovers = previewCovers,
            previewIllustIds = previewIllustIds,
        )
    }

    fun trendingTag(item: JSONObject): PixivTrendingTag? {
        val name = item.pixivText("tag") ?: return null
        val art = item.optJSONObject("illust")
        val cover = art?.takeIf { it.pixivNonNegativeInt("x_restrict") == 0 }
            ?.let { previewImage(it.optJSONObject("image_urls")) }
        return PixivTrendingTag(name, item.pixivText("translated_name")?.takeIf { it != name }, cover)
    }

    fun artistCard(user: JSONObject, followed: Boolean?): SearchBook? {
        val uid = user.optString("id").trim().takeIf { PIXIV_ID_RE.matches(it) } ?: return null
        val name = user.optString("name").trim().ifBlank { "Pixiv ${tr("画师")} $uid" }
        return SearchBook(
            id = PIXIV_USER_PREFIX + uid,
            sourceId = PIXIV_SOURCE_ID,
            title = name,
            author = "${tr("画师")} · ID $uid",
            cover = userAvatar(user),
            format = tr("画师"),
            comicId = uid,
            comicInfo = ComicInfo(artists = listOf(name)),
            authorId = uid,
            authorFollowed = followed,
        )
    }
}

internal object PixivApi {
    fun safeNextUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.host != "app-api.pixiv.net" || url.port != 443) return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url.toString()
    }

    private fun oauthProblem(code: Int, body: String): Boolean =
        code == 401 || (code == 400 && (body.contains("OAuth", true) || body.contains("invalid_grant", true) || body.contains("Authorization", true)))

    private fun apiError(json: JSONObject): String? {
        val error = json.opt("error")
        val hasError = json.optBoolean("has_error", false) ||
            (error is String && error.isNotBlank()) || error is JSONObject ||
            (json.optJSONObject("errors")?.length() ?: 0) > 0
        if (!hasError) return null
        val message = when (error) {
            is String -> error
            is JSONObject -> error.optString("user_message").takeIf { it.isNotBlank() }
                ?: error.optString("message").takeIf { it.isNotBlank() }
                ?: error.optString("reason").takeIf { it.isNotBlank() }
            else -> null
        } ?: json.optString("message").takeIf { it.isNotBlank() && it != "null" }
        return message ?: tr("Pixiv 接口返回错误")
    }

    private suspend fun executeOnce(build: (String) -> Request, token: String, allowRetry: Boolean): String {
        val request = build(token)
        val (code, body) = try {
            PixivAuth.httpClient().newCall(request).executeCancellable().use { response ->
                response.code to response.readSourceText()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val message = when (classifyPixivNetworkFailure(e)) {
                PixivNetworkFailure.DNS -> tr("无法解析 Pixiv 域名，请检查当前网络")
                PixivNetworkFailure.TLS -> tr("Pixiv 安全连接校验失败，请检查网络和系统日期")
                PixivNetworkFailure.TIMEOUT -> tr("连接 Pixiv 超时，请稍后重试")
                PixivNetworkFailure.UNREACHABLE -> tr("当前网络无法连接 Pixiv，请确认原站能否打开")
                PixivNetworkFailure.OTHER -> tr("Pixiv 连接失败，请检查当前网络")
            }
            throw SourceException.NetworkError(message, e)
        }
        if (oauthProblem(code, body)) {
            if (allowRetry) {
                val fresh = PixivAuth.refreshAfterAuthError(token)
                return executeOnce(build, fresh, allowRetry = false)
            }
            throw SourceException.LoginRequired
        }
        when (code) {
            403 -> throw SourceException.NetworkError(tr("Pixiv 拒绝访问（HTTP 403），请稍后重试"))
            404 -> throw SourceException.BookNotFound
            429 -> throw SourceException.NetworkError(tr("Pixiv 请求过于频繁，请稍后重试"))
        }
        if (code !in 200..299) throw SourceException.NetworkError(tr("Pixiv 接口返回 HTTP %d").format(code))
        return body
    }

    suspend fun novelHtml(id: String): String = withContext(Dispatchers.IO) {
        require(PIXIV_ID_RE.matches(id))
        executeOnce({ token ->
            PixivAuth.applyApiHeaders(Request.Builder().url(PixivAuth.API_BASE + "/webview/v2/novel?id=$id"), token).build()
        }, PixivAuth.validAccessToken(), allowRetry = true)
    }

    suspend fun getJson(pathOrUrl: String): JSONObject = withContext(Dispatchers.IO) {
        val url = if (pathOrUrl.startsWith("https://")) {
            safeNextUrl(pathOrUrl) ?: throw SourceException.ParseError(tr("Pixiv 分页地址无效"))
        } else PixivAuth.API_BASE + pathOrUrl
        val body = executeOnce({ token ->
            PixivAuth.applyApiHeaders(Request.Builder().url(url).get(), token).build()
        }, PixivAuth.validAccessToken(), allowRetry = true)
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw SourceException.ParseError(tr("Pixiv 返回数据格式异常"))
        apiError(json)?.let { throw SourceException.ParseError(it) }
        json
    }

    private suspend fun postForm(path: String, fields: Map<String, String>): JSONObject? =
        postFormPairs(path, fields.entries.map { it.key to it.value })

    internal suspend fun postFormPairs(path: String, fields: List<Pair<String, String>>): JSONObject? = withContext(Dispatchers.IO) {
        val url = PixivAuth.API_BASE + path
        val form = FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }
        val body = executeOnce({ token ->
            PixivAuth.applyApiHeaders(Request.Builder().url(url).post(form.build()), token).build()
        }, PixivAuth.validAccessToken(), allowRetry = true)
        if (body.isBlank()) return@withContext null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
        apiError(json)?.let { throw SourceException.ParseError(it) }
        json
    }

    suspend fun setFollow(userId: String, follow: Boolean, restrict: String = "public"): SourceResult<Boolean> {
        val uid = userId.trim().takeIf { PIXIV_ID_RE.matches(it) }
            ?: return SourceResult.Error(SourceException.ParseError(tr("画师 ID 无效")))
        if (!PixivAuth.isLoggedIn()) return SourceResult.Error(SourceException.LoginRequired)
        return try {
            val path = if (follow) "/v1/user/follow/add" else "/v1/user/follow/delete"
            val fields = if (follow) mapOf("user_id" to uid, "restrict" to restrict) else mapOf("user_id" to uid)
            postForm(path, fields)
            SourceResult.Success(follow)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("关注操作失败"), e))
        }
    }

    suspend fun setBookmark(
        illustId: String,
        privateBookmark: Boolean = false,
        tags: List<String> = emptyList(),
    ): SourceResult<Boolean> {
        val id = illustId.trim().takeIf { PIXIV_ID_RE.matches(it) }
            ?: return SourceResult.Error(SourceException.ParseError(tr("Pixiv 作品编号无效")))
        if (!PixivAuth.isLoggedIn()) return SourceResult.Error(SourceException.LoginRequired)
        return try {
            val fields = mutableListOf(
                "illust_id" to id,
                "restrict" to if (privateBookmark) "private" else "public",
            )
            tags.map(String::trim).filter(String::isNotEmpty).distinct().take(10).forEach { tag ->
                fields += "tags[]" to tag.take(60)
            }
            postFormPairs("/v2/illust/bookmark/add", fields)
            SourceResult.Success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("收藏操作失败"), e))
        }
    }

    suspend fun removeBookmark(illustId: String): SourceResult<Boolean> {
        val id = illustId.trim().takeIf { PIXIV_ID_RE.matches(it) }
            ?: return SourceResult.Error(SourceException.ParseError(tr("Pixiv 作品编号无效")))
        if (!PixivAuth.isLoggedIn()) return SourceResult.Error(SourceException.LoginRequired)
        return try {
            postForm("/v1/illust/bookmark/delete", mapOf("illust_id" to id))
            SourceResult.Success(false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("取消收藏失败"), e))
        }
    }
}

class PixivSource(
    context: Context? = null,
    private val commentHost: HttpUrl = "https://www.pixiv.net/".toHttpUrl(),
    commentClient: () -> OkHttpClient = PixivAuth::httpClient,
) : ComicSource {
    init {
        context?.let { PixivAuth.init(it) }
    }

    override val id: String = PIXIV_SOURCE_ID
    override val name: String = "Pixiv"
    override val supportsNovelComments = true
    private val commentTransport by lazy { CommentHttp(commentClient(), name) }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        getBookReviews(bookId, null).map { page ->
            ChapterCommentSummary(id, name, bookId, chapterId, bookReviewCount = page.totalCount ?: page.items.size)
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> =
        SourceResult.Success(NovelCommentPage(emptyList()))

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("Pixiv 插画评论") {
            if (!PIXIV_ID_RE.matches(bookId)) return@commentResult NovelCommentPage(emptyList())
            val offset = if (cursor == null) 0 else cursor.toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE - 20 }
                ?: throw SourceException.ParseError("Pixiv 插画评论分页无效")
            val url = commentHost.newBuilder().addPathSegments("ajax/illusts/comments/roots")
                .addQueryParameter("illust_id", bookId).addQueryParameter("offset", offset.toString())
                .addQueryParameter("limit", "20").addQueryParameter("lang", "zh").build()
            val body = artworkCommentBody(url, bookId)
            val rows = body.getJSONArray("comments")
            val items = rows.objects().mapNotNull { row ->
                if (row.flag("deleted") || row.flag("isDeleted")) return@mapNotNull null
                val id = row.stringOrNull("id") ?: return@mapNotNull null
                val content = row.stringOrNull("comment")?.trim() ?: return@mapNotNull null
                val hasReplies = row.flag("hasReplies")
                NovelCommentItem(id, row.stringOrNull("userName").orEmpty(), row.stringOrNull("img"), content,
                    createdAtText = row.stringOrNull("commentDate"), providerId = PIXIV_SOURCE_ID,
                    canLoadMoreReplies = hasReplies, hasReplies = hasReplies)
            }.distinctBy { it.id }
            val next = (offset + rows.length()).toString().takeIf { rows.length() > 0 && body.flag("hasNext") }
            NovelCommentPage(items, next != null, next, body.intOrNull("totalCount")?.coerceAtLeast(items.size))
        }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("Pixiv 插画回复") {
        if (!PIXIV_ID_RE.matches(bookId)) return@commentResult NovelCommentReplyPage(emptyList())
        if (!PIXIV_ID_RE.matches(commentId)) throw SourceException.ParseError("Pixiv 评论编号无效")
        val page = commentPageNumber(cursor, name)
        val url = commentHost.newBuilder().addPathSegments("ajax/illusts/comments/replies")
            .addQueryParameter("comment_id", commentId).addQueryParameter("page", page.toString())
            .addQueryParameter("lang", "zh").build()
        val body = artworkCommentBody(url, bookId)
        val rows = body.getJSONArray("comments")
        val items = rows.objects().mapNotNull { row ->
            if (row.flag("deleted") || row.flag("isDeleted")) return@mapNotNull null
            val id = row.stringOrNull("id") ?: return@mapNotNull null
            val content = row.stringOrNull("comment")?.trim() ?: return@mapNotNull null
            NovelCommentReply(id, row.stringOrNull("userName").orEmpty(), row.stringOrNull("replyToUserName"),
                content, createdAtText = row.stringOrNull("commentDate"))
        }.distinctBy { it.id }
        NovelCommentReplyPage(items, (page + 1).toString().takeIf { rows.length() > 0 && body.flag("hasNext") })
    }

    private suspend fun artworkCommentBody(url: HttpUrl, bookId: String): JSONObject {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("Referer", "https://www.pixiv.net/artworks/$bookId")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36").build()
        val result = commentTransport.json(request)
        if (result.optBoolean("error", true)) throw SourceException.ParseError("Pixiv 插画评论暂时不可用")
        return result.getJSONObject("body")
    }

    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        supportDownload = true,
        searchRequiresLogin = true,
        downloadRequiresLogin = true,
        supportComic = true,
    )
    override val loginUsesBearerToken: Boolean = true

    private val illustCache = object : LinkedHashMap<String, JSONObject>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JSONObject>?): Boolean = size > 24
    }

    private val workCache = object : LinkedHashMap<String, PixivWork>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PixivWork>?): Boolean = size > 512
    }
    private var workCacheSession: PixivStateStore.Session? = null

    private fun syncWorkCache(session: PixivStateStore.Session) {
        if (workCacheSession != session) {
            workCache.clear()
            workCacheSession = session
        }
    }

    internal fun workMetadata(illustId: String): PixivWork? = synchronized(workCache) {
        val session = PixivStateStore.snapshot()
        syncWorkCache(session)
        if (!PixivAuth.isLoggedIn()) null else workCache[illustId]
    }

    private fun rememberWork(
        illust: JSONObject,
        session: PixivStateStore.Session,
        existingBook: SearchBook? = null,
        includeMedia: Boolean = false,
    ): PixivWork? {
        val parsed = PixivParser.work(illust, existingBook, includeMedia) ?: return null
        val work = if (session.ownerId != null) parsed else parsed.copy(bookmarked = null)
        synchronized(workCache) {
            if (PixivStateStore.snapshot() != session || !PixivAuth.isLoggedIn()) return null
            syncWorkCache(session)
            workCache[work.book.id] = work
        }
        PixivStateStore.rememberBookmark(session, work.book.id, work.bookmarked)
        return work
    }

    private fun legacyBook(illust: JSONObject, session: PixivStateStore.Session): SearchBook? =
        PixivParser.searchBook(illust)?.also { rememberWork(illust, session, it) }

    private fun cleanId(raw: String): String =
        raw.trim().takeIf { PIXIV_ID_RE.matches(it) } ?: throw SourceException.ParseError(tr("Pixiv 作品编号无效"))

    private suspend fun fetchIllust(id: String): JSONObject {
        synchronized(illustCache) { illustCache[id] }?.let { return it }
        val root = PixivApi.getJson("/v1/illust/detail?filter=for_android&illust_id=$id")
        val illust = root.optJSONObject("illust") ?: throw SourceException.ParseError(tr("Pixiv 未返回作品信息"))
        synchronized(illustCache) { illustCache[id] = illust }
        return illust
    }

    private suspend fun optionalJson(path: String): JSONObject? = try {
        PixivApi.getJson(path)
    } catch (e: CancellationException) {
        throw e
    } catch (_: SourceException) {
        null
    } catch (_: Exception) {
        null
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> = withContext(Dispatchers.IO) {
        try {
            if (!PixivAuth.isLoggedIn()) return@withContext SourceResult.Error(SourceException.LoginRequired)
            val session = PixivStateStore.snapshot()
            val query = keyword.trim()
            if (query.isEmpty()) return@withContext SourceResult.Success(emptyList())
            val books = LinkedHashMap<String, SearchBook>()
            if (PIXIV_ID_RE.matches(query)) {
                // Numeric queries may be an artist id or an artwork id: show the artist card first,
                // followed by the artwork whose id matches exactly, then normal search results.
                optionalJson("/v1/user/detail?filter=for_android&user_id=$query")?.let { root ->
                    val user = root.optJSONObject("user")
                    val followed = PixivParser.followed(root, user)
                    user?.let { PixivParser.artistCard(it, followed) }?.let { books[it.id] = it }
                }
                optionalJson("/v1/illust/detail?filter=for_android&illust_id=$query")
                    ?.optJSONObject("illust")?.let { legacyBook(it, session) }
                    ?.let { books.putIfAbsent(it.id, it) }
            }
            val exactTag = query.startsWith("#")
            val word = query.removePrefix("#").trim()
            if (word.isNotEmpty()) {
                val encoded = URLEncoder.encode(word, "UTF-8")
                if (!exactTag) {
                    // Clicking an artist card searches the artist name: pin the exact-name artist
                    // and their works above the general tag/title results.
                    val previews = optionalJson("/v1/search/user?filter=for_android&word=$encoded")
                        ?.optJSONArray("user_previews")
                    if (previews != null) {
                        for (index in 0 until previews.length()) {
                            val preview = previews.optJSONObject(index) ?: continue
                            val user = preview.optJSONObject("user") ?: continue
                            if (!user.optString("name").trim().equals(word, ignoreCase = true)) continue
                            val followed = PixivParser.followed(preview, user)
                            PixivParser.artistCard(user, followed)?.let { books.putIfAbsent(it.id, it) }
                            val uid = user.optString("id").trim().takeIf { PIXIV_ID_RE.matches(it) }
                            if (uid != null) {
                                for (type in listOf("illust", "manga")) {
                                    val works = optionalJson("/v1/user/illusts?filter=for_android&user_id=$uid&type=$type")
                                        ?.optJSONArray("illusts") ?: continue
                                    for (workIndex in 0 until works.length()) {
                                        val book = works.optJSONObject(workIndex)?.let { legacyBook(it, session) } ?: continue
                                        books.putIfAbsent(book.id, book)
                                    }
                                }
                            }
                            break
                        }
                    }
                }
                val target = if (exactTag) "exact_match_for_tags" else "partial_match_for_tags"
                val json = PixivApi.getJson(
                    "/v1/search/illust?filter=for_android&merge_plain_keyword_results=true&search_target=$target&sort=date_desc&word=$encoded"
                )
                val illusts = json.optJSONArray("illusts")
                if (illusts != null) {
                    for (index in 0 until illusts.length()) {
                        val book = illusts.optJSONObject(index)?.let { legacyBook(it, session) } ?: continue
                        books.putIfAbsent(book.id, book)
                    }
                }
            }
            SourceResult.Success(books.values.toList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 搜索失败：${e.message}", e))
        }
    }

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> = withContext(Dispatchers.IO) {
        try {
            if (bookId.startsWith(PIXIV_USER_PREFIX)) {
                return@withContext SourceResult.Error(SourceException.ParseError(tr("画师条目请点击搜索该画师")))
            }
            val id = cleanId(bookId)
            val illust = fetchIllust(id)
            val book = PixivParser.searchBook(illust)
                ?: throw SourceException.ParseError(tr("Pixiv 作品数据不完整"))
            SourceResult.Success(book)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 详情加载失败：${e.message}", e))
        }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> = withContext(Dispatchers.IO) {
        try {
            val id = cleanId(bookId)
            val illust = fetchIllust(id)
            val count = PixivParser.pageUrls(illust).size
            if (count == 0) return@withContext SourceResult.Error(SourceException.ParseError(tr("该作品没有可用图片")))
            val title = when {
                illust.optString("type") == "ugoira" -> tr("动图（静帧预览）")
                count > 1 -> tr("全 %d 页").format(count)
                else -> tr("单页")
            }
            SourceResult.Success(listOf(ComicChapter(id = id, title = title, order = 0f)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 目录加载失败：${e.message}", e))
        }
    }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> = withContext(Dispatchers.IO) {
        try {
            val id = cleanId(chapterId)
            val urls = PixivParser.pageUrls(fetchIllust(id))
            if (urls.isEmpty()) SourceResult.Error(SourceException.ParseError(tr("该作品没有可用图片")))
            else SourceResult.Success(urls)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 图片加载失败：${e.message}", e))
        }
    }

    override suspend fun getChapterImageHeaders(chapterId: String, urls: List<String>): Map<String, Map<String, String>> =
        urls.associateWith(::pixivImageHeaders)

    override suspend fun getCoverHeaders(url: String): Map<String, String> = pixivImageHeaders(url)

    override fun peekCoverRequest(url: String): com.example.source.CoverRequest =
        com.example.source.CoverRequest(url, pixivImageHeaders(url))

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError(tr("漫画源按章节在线阅读/下载，不支持单文件下载")))

    override suspend fun getShareUrl(bookId: String): String? =
        bookId.trim().takeIf { PIXIV_ID_RE.matches(it) }?.let { "https://www.pixiv.net/artworks/$it" }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> = withContext(Dispatchers.IO) {
        try {
            val code = credential.extraData["pixiv_code"] ?: credential.extraData["authorization_code"]
            val verifier = credential.extraData["code_verifier"]
            when {
                !code.isNullOrBlank() && !verifier.isNullOrBlank() -> {
                    PixivAuth.exchangeCode(code, verifier)
                    SourceResult.Success(true)
                }
                credential.cookie?.isNotBlank() == true -> {
                    PixivAuth.loginFromPastedText(credential.cookie.orEmpty())
                    SourceResult.Success(true)
                }
                credential.username.isNotBlank() || credential.password.isNotBlank() -> {
                    PixivAuth.loginFromPastedText(listOf(credential.username, credential.password).filter { it.isNotBlank() }.joinToString("\n"))
                    SourceResult.Success(true)
                }
                else -> SourceResult.Error(SourceException.LoginError(
                    SourceException.LoginFailureKind.CREDENTIALS, tr("请粘贴 Pixiv refresh_token 或使用网页登录"),
                ))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException.LoginError) {
            SourceResult.Error(e)
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 登录失败：${e.message}", e))
        }
    }

    override suspend fun logout() = PixivAuth.logout()

    override suspend fun isLoggedIn(): Boolean = PixivAuth.isLoggedIn()

    override suspend fun getAuthenticationState(): AuthenticationState =
        if (PixivAuth.isLoggedIn()) AuthenticationState.Authenticated else AuthenticationState.Required

    // ---------------------------------------------------------------- discover

    private val rankingFeeds = listOf(
        DiscoverFeed("px:rank:day", "日榜", "ranking", "日榜"),
        DiscoverFeed("px:rank:week", "周榜", "ranking", "周榜"),
        DiscoverFeed("px:rank:month", "月榜", "ranking", "月榜"),
        DiscoverFeed("px:rank:original", "原创周榜", "ranking", "原创"),
        DiscoverFeed("px:rank:rookie", "新人周榜", "ranking", "新人"),
        DiscoverFeed("px:rank:male", "男性向日榜", "ranking", "男性向"),
        DiscoverFeed("px:rank:female", "女性向日榜", "ranking", "女性向"),
    )

    private val fixedFeeds = listOf(
        DiscoverFeed("px:recommend:illust", "插画推荐", "recommend"),
        DiscoverFeed("px:recommend:manga", "漫画推荐", "recommend"),
        DiscoverFeed("px:follow", "关注画师更新", "updates", "最新"),
        DiscoverFeed("px:bookmarks:public", "我的收藏（公开）", "recommend"),
        DiscoverFeed("px:bookmarks:private", "我的收藏（私密）", "recommend"),
    ) + rankingFeeds

    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> = withContext(Dispatchers.IO) {
        try {
            val categories = if (resolveDynamic && PixivAuth.isLoggedIn()) loadTrendingTags() else emptyList()
            SourceResult.Success(DiscoverCatalog(
                feeds = fixedFeeds,
                categories = categories,
                dynamicCategories = true,
                declared = true,
            ))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 发现目录加载失败：${e.message}", e))
        }
    }

    private suspend fun loadTrendingTags(): List<DiscoverNativeCategory> {
        val json = PixivApi.getJson("/v1/trending-tags/illust?filter=for_android")
        val array = json.optJSONArray("trend_tags") ?: return emptyList()
        val tags = ArrayList<DiscoverNativeCategory>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val tag = item.optString("tag").trim().takeIf { it.isNotBlank() && it != "null" } ?: continue
            val translated = item.optString("translated_name").trim()
                .takeIf { it.isNotBlank() && it != "null" && it != tag }
            val label = if (translated.isNullOrBlank()) tag else "$translated（$tag）"
            val id = PIXIV_TAG_PREFIX + URLEncoder.encode(tag, "UTF-8")
            tags.add(DiscoverNativeCategory(id = id, label = label, group = tr("热门标签")))
        }
        return tags.distinctBy { it.id }
    }

    private suspend fun illustFeedPage(firstUrl: String, query: DiscoverQuery, origin: String, ranked: Boolean): SourceResult<DiscoverPage> {
        val url = if (query.cursor != null) {
            PixivApi.safeNextUrl(query.cursor) ?: return SourceResult.Success(DiscoverPage(supported = true, entries = emptyList(), hasMore = false))
        } else if (firstUrl.startsWith("https://")) {
            PixivApi.safeNextUrl(firstUrl) ?: return SourceResult.Success(DiscoverPage(supported = false, notice = tr("Pixiv 分页地址无效")))
        } else PixivAuth.API_BASE + firstUrl
        val session = PixivStateStore.snapshot()
        val json = PixivApi.getJson(url)
        val array = json.optJSONArray("illusts")
        val entries = ArrayList<DiscoverEntry>()
        if (array != null) {
            for (index in 0 until array.length()) {
                val illust = array.optJSONObject(index) ?: continue
                val book = legacyBook(illust, session) ?: continue
                val order = query.offset + entries.size + 1
                entries.add(DiscoverEntry(
                    book = book,
                    updatedAt = DiscoverEngine.parseDate(illust.optString("create_date")),
                    rank = if (ranked) order else null,
                    native = true,
                    nativeOrder = order,
                    origin = origin,
                ))
            }
        }
        val next = PixivApi.safeNextUrl(json.optString("next_url"))
        return SourceResult.Success(DiscoverPage(
            entries = entries,
            hasMore = next != null,
            nextCursor = next,
            native = true,
        ))
    }

    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = withContext(Dispatchers.IO) {
        try {
            if (!PixivAuth.isLoggedIn()) {
                return@withContext SourceResult.Error(SourceException.Unknown(tr("该源需要登录：请在书源管理中登录")))
            }
            val tag = query.categoryId?.takeIf { it.startsWith(PIXIV_TAG_PREFIX) }?.let { raw ->
                runCatching { URLDecoder.decode(raw.removePrefix(PIXIV_TAG_PREFIX), "UTF-8") }.getOrNull()
            }
            if (!tag.isNullOrBlank()) {
                val encoded = URLEncoder.encode(tag, "UTF-8")
                return@withContext illustFeedPage(
                    "/v1/search/illust?filter=for_android&merge_plain_keyword_results=true&search_target=partial_match_for_tags&sort=date_desc&word=$encoded",
                    query, "#$tag", ranked = false,
                )
            }
            val result = when (query.feedId) {
                "px:recommend:illust" -> illustFeedPage(
                    "/v1/illust/recommended?filter=for_android&include_ranking_label=true", query, tr("插画推荐"), ranked = false,
                )
                "px:recommend:manga" -> illustFeedPage(
                    "/v1/manga/recommended?filter=for_android&include_ranking_label=true", query, tr("漫画推荐"), ranked = false,
                )
                "px:follow" -> illustFeedPage(
                    "/v2/illust/follow?filter=for_android&restrict=all", query, tr("关注画师更新"), ranked = false,
                )
                "px:bookmarks:public", "px:bookmarks:private" -> {
                    val uid = currentUserId()
                    if (uid == null) {
                        SourceResult.Success(DiscoverPage(supported = true, notice = tr("请重新登录 Pixiv 以加载我的收藏")))
                    } else {
                        val restrict = if (query.feedId == "px:bookmarks:private") "private" else "public"
                        val label = if (restrict == "private") tr("我的收藏（私密）") else tr("我的收藏（公开）")
                        illustFeedPage(
                            "/v1/user/bookmarks/illust?filter=for_android&user_id=$uid&restrict=$restrict",
                            query, label, ranked = false,
                        )
                    }
                }
                "px:rank:day" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=day", query, tr("日榜"), ranked = true)
                "px:rank:week" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=week", query, tr("周榜"), ranked = true)
                "px:rank:month" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=month", query, tr("月榜"), ranked = true)
                "px:rank:original" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=week_original", query, tr("原创周榜"), ranked = true)
                "px:rank:rookie" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=week_rookie", query, tr("新人周榜"), ranked = true)
                "px:rank:male" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=day_male", query, tr("男性向日榜"), ranked = true)
                "px:rank:female" -> illustFeedPage("/v1/illust/ranking?filter=for_android&mode=day_female", query, tr("女性向日榜"), ranked = true)
                else -> SourceResult.Success(DiscoverPage(supported = false, notice = tr("Pixiv 未提供此栏目")))
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException.LoginRequired) {
            SourceResult.Error(SourceException.Unknown(tr("该源需要登录：请在书源管理中登录")))
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 发现连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown("Pixiv 发现加载失败：${e.message}", e))
        }
    }

    private suspend fun <T> galleryResult(block: suspend (PixivStateStore.Session) -> T): SourceResult<T> {
        if (!PixivAuth.isLoggedIn()) return SourceResult.Error(SourceException.LoginRequired)
        val session = PixivStateStore.snapshot()
        return try {
            val data = block(session)
            if (PixivStateStore.snapshot() != session || !PixivAuth.isLoggedIn()) {
                SourceResult.Error(SourceException.LoginRequired)
            } else SourceResult.Success(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: IOException) {
            SourceResult.Error(SourceException.NetworkError(tr("Pixiv 连接失败"), e))
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(tr("Pixiv 返回数据格式异常"), e))
        }
    }

    internal suspend fun artwork(illustId: String, allowRestricted: Boolean = true): SourceResult<PixivWork> = galleryResult { session ->
        val id = cleanId(illustId)
        // The legacy LRU can hold a previous session's raw bookmark flags; do not read it here.
        val raw = PixivApi.getJson("/v1/illust/detail?filter=for_android&illust_id=$id").optJSONObject("illust")
            ?: throw SourceException.ParseError(tr("Pixiv 未返回作品信息"))
        val xRestrict = raw.pixivNonNegativeInt("x_restrict")
        if (raw.pixivText("id") != id || xRestrict == null || (!allowRestricted && xRestrict != 0)) {
            throw SourceException.BookNotFound
        }
        rememberWork(raw, session, includeMedia = true) ?: throw SourceException.ParseError(tr("Pixiv 作品数据不完整"))
    }

    internal suspend fun artistProfile(userId: String): SourceResult<PixivArtistProfile> = galleryResult { session ->
        val id = cleanId(userId)
        val root = PixivApi.getJson("/v1/user/detail?filter=for_android&user_id=$id")
        val profile = PixivParser.artistProfile(root)?.takeIf { it.id == id }
            ?: throw SourceException.ParseError(tr("Pixiv 返回数据格式异常"))
        PixivStateStore.rememberFollow(session, id, profile.following)
        if (session.ownerId == null) profile.copy(following = null) else profile
    }

    internal suspend fun artistWorks(
        userId: String,
        manga: Boolean = false,
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivWork>> = galleryResult { session ->
        val id = cleanId(userId)
        val type = if (manga) "manga" else "illust"
        val path = "/v1/user/illusts"
        val scope = mapOf("user_id" to id, "type" to type)
        val url = cursor?.let { scopedCursor(it, path, scope) ?: throw invalidCursor() }
            ?: "$path?filter=for_android&user_id=$id&type=$type"
        typedWorkPage(url, path, scope, session, artistId = id, allowRestricted = allowRestricted)
    }

    internal suspend fun artistBookmarks(
        userId: String,
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivWork>> = galleryResult { session ->
        val id = cleanId(userId)
        val path = "/v1/user/bookmarks/illust"
        val url = cursor?.let { PixivApi.safeNextUrl(it) ?: throw invalidCursor() }
            ?: "$path?filter=for_android&user_id=$id&restrict=public"
        typedWorkPage(url, path, mapOf("user_id" to id, "restrict" to "public"), session, allowRestricted = allowRestricted, strictCursor = false)
    }

    private suspend fun currentUserId(): String? =
        PixivAuth.userId.takeIf { PIXIV_ID_RE.matches(it) }
            ?: runCatching {
                val me = PixivApi.getJson("/v1/user")
                (me.optJSONObject("user") ?: me).pixivText("id")?.takeIf { PIXIV_ID_RE.matches(it) }
            }.getOrNull()

    internal suspend fun followingArtists(
        restrict: String = "public",
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivArtistProfile>> = galleryResult { session ->
        if (restrict != "public" && restrict != "private") {
            throw SourceException.ParseError(tr("Pixiv 返回数据格式异常"))
        }
        val uid = currentUserId() ?: throw SourceException.LoginRequired
        val url = cursor?.let { PixivApi.safeNextUrl(it) ?: throw invalidCursor() }
            ?: "/v1/user/following?filter=for_android&user_id=$uid&restrict=$restrict"
        val root = PixivApi.getJson(url)
        val array = root.optJSONArray("user_previews")
        val profiles = (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val preview = array?.optJSONObject(i) ?: return@mapNotNull null
            val profile = PixivParser.artistProfile(preview, allowRestricted = allowRestricted) ?: return@mapNotNull null
            val effectiveFollow = profile.following ?: true
            PixivStateStore.rememberFollow(session, profile.id, effectiveFollow)
            if (session.ownerId == null) profile.copy(following = null) else profile.copy(following = effectiveFollow)
        }.distinctBy { it.id }
        val next = PixivApi.safeNextUrl(root.pixivText("next_url"))?.takeUnless { it == url }
        PixivPage(profiles, next)
    }

    internal suspend fun relatedArtists(
        userId: String,
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivArtistProfile>> = galleryResult { session ->
        val id = cleanId(userId)
        val url = cursor?.let { PixivApi.safeNextUrl(it) ?: throw invalidCursor() }
            ?: "/v1/user/related?filter=for_android&seed_user_id=$id"
        val root = PixivApi.getJson(url)
        val array = root.optJSONArray("user_previews")
        val profiles = (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val preview = array?.optJSONObject(i) ?: return@mapNotNull null
            val profile = PixivParser.artistProfile(preview, allowRestricted = allowRestricted) ?: return@mapNotNull null
            PixivStateStore.rememberFollow(session, profile.id, profile.following)
            if (session.ownerId == null) profile.copy(following = null) else profile
        }.distinctBy { it.id }
        val next = PixivApi.safeNextUrl(root.pixivText("next_url"))?.takeUnless { it == url }
        PixivPage(profiles, next)
    }

    internal suspend fun relatedArtworks(
        illustId: String,
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivWork>> = galleryResult { session ->
        val id = cleanId(illustId)
        val path = "/v2/illust/related"
        val url = cursor?.let { PixivApi.safeNextUrl(it) ?: throw invalidCursor() }
            ?: "$path?filter=for_android&illust_id=$id"
        typedWorkPage(url, path, mapOf("illust_id" to id), session, allowRestricted = allowRestricted, strictCursor = false)
    }

    internal suspend fun comments(illustId: String): SourceResult<List<String>> = galleryResult {
        val id = cleanId(illustId)
        val root = PixivApi.getJson("/v3/illust/comments?illust_id=$id")
        val array = root.optJSONArray("comments")
        (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val item = array?.optJSONObject(i) ?: return@mapNotNull null
            val text = item.pixivText("comment") ?: return@mapNotNull null
            val user = item.optJSONObject("user")?.pixivText("name") ?: tr("匿名")
            "$user：$text"
        }.take(50)
    }

    internal suspend fun ugoiraMetadata(illustId: String): SourceResult<Pair<String, List<Pair<String, Int>>>?> = galleryResult {
        val id = cleanId(illustId)
        val root = PixivApi.getJson("/v1/ugoira/metadata?illust_id=$id")
        val meta = root.optJSONObject("ugoira_metadata") ?: return@galleryResult null
        val zipUrl = safePixivMediaUrl(meta.optJSONObject("zip_urls")?.pixivText("medium")) ?: return@galleryResult null
        val framesArray = meta.optJSONArray("frames") ?: return@galleryResult null
        val frames = (0 until framesArray.length()).mapNotNull { i ->
            val f = framesArray.optJSONObject(i) ?: return@mapNotNull null
            val file = f.pixivText("file") ?: return@mapNotNull null
            val delay = f.pixivNonNegativeInt("delay")?.coerceIn(10, 60_000) ?: return@mapNotNull null
            file to delay
        }
        if (frames.isEmpty()) null else zipUrl to frames
    }

    internal suspend fun setBookmark(
        illustId: String,
        privateBookmark: Boolean = false,
        tags: List<String> = emptyList(),
    ): SourceResult<Boolean> {
        val session = PixivStateStore.snapshot()
        val result = PixivApi.setBookmark(illustId, privateBookmark, tags)
        if (result is SourceResult.Success) PixivStateStore.rememberBookmark(session, illustId.trim(), true)
        return result
    }

    internal suspend fun removeBookmark(illustId: String): SourceResult<Boolean> {
        val session = PixivStateStore.snapshot()
        val result = PixivApi.removeBookmark(illustId)
        if (result is SourceResult.Success) PixivStateStore.rememberBookmark(session, illustId.trim(), false)
        return result
    }

    internal suspend fun ranking(
        mode: String,
        date: String? = null,
        cursor: String? = null,
        allowRestricted: Boolean = true,
    ): SourceResult<PixivPage<PixivWork>> = galleryResult { session ->
        val allowedModes = setOf("day", "week", "month", "week_original", "week_rookie", "day_male", "day_female")
        if (mode !in allowedModes) throw invalidCursor()
        if (date != null && !isValidPixivRankingDate(date)) throw invalidCursor()
        val path = "/v1/illust/ranking"
        val scope = mapOf("mode" to mode, "date" to date)
        val url = cursor?.let { scopedCursor(it, path, scope) ?: throw invalidCursor() }
            ?: "$path?filter=for_android&mode=$mode" + (date?.let { "&date=$it" } ?: "")
        typedWorkPage(url, path, scope, session, allowRestricted = allowRestricted)
    }

    internal suspend fun trendingTags(): SourceResult<List<PixivTrendingTag>> = galleryResult {
        val array = PixivApi.getJson("/v1/trending-tags/illust?filter=for_android")
            .optJSONArray("trend_tags")
        (0 until (array?.length() ?: 0)).mapNotNull {
            array?.optJSONObject(it)?.let(PixivParser::trendingTag)
        }.distinctBy(PixivTrendingTag::name)
    }

    private suspend fun typedWorkPage(
        url: String,
        path: String,
        scope: Map<String, String?>,
        session: PixivStateStore.Session,
        artistId: String? = null,
        allowRestricted: Boolean = true,
        strictCursor: Boolean = true,
    ): PixivPage<PixivWork> {
        val root = PixivApi.getJson(url)
        val array = root.optJSONArray("illusts")
        val works = (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val item = array?.optJSONObject(i) ?: return@mapNotNull null
            val xRestrict = item.pixivNonNegativeInt("x_restrict")
            if (xRestrict == null || (!allowRestricted && xRestrict != 0) ||
                (artistId != null && item.optJSONObject("user")?.pixivText("id") != artistId)
            ) return@mapNotNull null
            rememberWork(item, session)
        }.distinctBy { it.book.id }
        val next = if (strictCursor) {
            scopedCursor(root.pixivText("next_url"), path, scope)?.takeUnless { it == url }
        } else {
            PixivApi.safeNextUrl(root.pixivText("next_url"))?.takeUnless { it == url }
        }
        return PixivPage(works, next)
    }

    private fun invalidCursor() = SourceException.ParseError(tr("Pixiv 分页地址无效"))

    private fun scopedCursor(raw: String?, path: String, scope: Map<String, String?>): String? {
        val url = PixivApi.safeNextUrl(raw)?.toHttpUrlOrNull() ?: return null
        if (url.encodedPath != path || url.fragment != null) return null
        if (!url.queryParameterNames.all { it == "filter" || it == "offset" || it in scope }) return null
        val offset = url.queryParameterValues("offset").singleOrNull()?.toIntOrNull() ?: return null
        if (offset <= 0) return null
        val filter = url.queryParameterValues("filter")
        if (filter.isNotEmpty() && filter != listOf("for_android")) return null
        if (scope.any { (key, expected) ->
            val values = url.queryParameterValues(key)
            if (expected == null) values.isNotEmpty() else values != listOf(expected)
        }) return null
        return url.toString()
    }

    suspend fun followArtist(userId: String, follow: Boolean, restrict: String = "public"): SourceResult<Boolean> {
        if (restrict != "public" && restrict != "private") {
            return SourceResult.Error(SourceException.ParseError(tr("Pixiv 返回数据格式异常")))
        }
        val session = PixivStateStore.snapshot()
        val result = PixivApi.setFollow(userId, follow, restrict)
        if (result is SourceResult.Success) PixivStateStore.rememberFollow(session, userId.trim(), follow)
        return result
    }
}
