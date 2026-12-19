package com.example.source.impl

import android.content.Context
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    private suspend fun postForm(path: String, fields: Map<String, String>): JSONObject? = withContext(Dispatchers.IO) {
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
            SourceResult.Success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceException) {
            SourceResult.Error(e)
        } catch (e: Exception) {
            SourceResult.Error(SourceException.Unknown(e.message ?: tr("关注操作失败"), e))
        }
    }
}

class PixivSource(context: Context? = null) : ComicSource {
    init {
        context?.let { PixivAuth.init(it) }
    }

    override val id: String = PIXIV_SOURCE_ID
    override val name: String = "Pixiv"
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
                    ?.optJSONObject("illust")?.let { PixivParser.searchBook(it) }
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
                                        val book = works.optJSONObject(workIndex)?.let(PixivParser::searchBook) ?: continue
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
                        val book = illusts.optJSONObject(index)?.let(PixivParser::searchBook) ?: continue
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
        val json = PixivApi.getJson(url)
        val array = json.optJSONArray("illusts")
        val entries = ArrayList<DiscoverEntry>()
        if (array != null) {
            for (index in 0 until array.length()) {
                val illust = array.optJSONObject(index) ?: continue
                val book = PixivParser.searchBook(illust) ?: continue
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

    suspend fun followArtist(userId: String, follow: Boolean, restrict: String = "public"): SourceResult<Boolean> =
        PixivApi.setFollow(userId, follow, restrict)
}
