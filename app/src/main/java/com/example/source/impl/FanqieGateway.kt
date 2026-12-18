package com.example.source.impl

import com.example.i18n.tr

import com.example.source.*
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalogRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/** Anonymous public catalogues; chapter text is supplied by the named third-party API. */
internal class FanqieGateway(private val http: OkHttpClient, testClient: OkHttpClient? = null) {
    private val managedHttp by lazy { ManagedNativeNovelTransport(setOf("novel.snssdk.com", "fanqienovel.com"), testClient) }
    private fun rules() = ManagedSourceCatalogRegistry.currentNativeNovel("fanqie")
    private val notice = "搜索与目录来自番茄公开接口，书荒殿补充检索；正文由张老师API提供。接口可能缺章或停止服务，更新与覆盖以实际返回为准。"
    private companion object {
        /** Illustrations inside chapter bodies are relative paths; resolve them here. */
        const val BASE_URL = "https://fanqienovel.com/"
    }
    private fun id(value: String) = value.also { require(it.matches(Regex("[0-9]{18,20}"))) { tr("番茄小说标识无效") } }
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
    private fun api(action: String, parameter: String, value: String) = "https://biek.top/api/fq.php".toHttpUrl()
        .newBuilder().addQueryParameter("action", action).addQueryParameter(parameter, value).build()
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
    suspend fun detail(bookId: String): SearchBook {
        id(bookId)
        val active = rules()
        if (active != null) {
            val url = BASE_URL.toHttpUrl().newBuilder().addPathSegments("page/$bookId").build()
            val doc = managedHttp.html(url)
            val title = (doc.managedValue(active, "detailTitle")
                ?: doc.selectFirst("h1")?.text()).orEmpty()
            require(title.isNotBlank() && !title.contains("***") && title.none { it.code in 0xe000..0xf8ff }) {
                "Official Fanqie page did not return a plain-text book title"
            }
            val author = doc.managedValue(active, "detailAuthor").orEmpty()
            val synopsis = doc.managedValue(active, "detailSynopsis")
            val toc = chapters(bookId, active)
            return SearchBook(bookId, "fanqie", title, author, format = "epub", language = "中文", description = synopsis,
                novelInfo = NovelInfo(synopsis = synopsis, chapterCount = toc.size, latestChapter = toc.last().title,
                    translation = "中文网文", notice = "书目与目录来自番茄公开页面；正文请在原站按权限阅读。"))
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
        val toc = chapters(bookId, active)
        return result.copy(novelInfo = result.novelInfo?.copy(chapterCount = toc.size, latestChapter = toc.last().title))
    }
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
            // The public text gateway is independent of that web presentation flag.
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
    suspend fun parts(chapterUrl: String): List<NovelPart> {
        val url = chapterUrl.toHttpUrl()
        require(url.scheme == "https" && url.host == "fanqienovel.com" && url.username.isEmpty() && url.password.isEmpty() &&
            Regex("^/reader/[0-9]{18,20}$").matches(url.encodedPath) && url.port == 443 &&
            url.query == null && url.fragment == null) { "番茄章节地址无效" }
        if (rules() != null) {
            throw SourceException.ParseError(tr("番茄当前未提供可验证的公开正文；请在番茄原站阅读"))
        }
        val data = json(api("content", "item_id", id(url.pathSegments.last())))
        return parseParts(data)
    }

    /**
     * Tolerant chapter-body parsing for the third-party gateway.
     *
     * The gateway answers in several shapes and the previous version rejected every body that
     * merely contained an `<img>` (a legal illustration) or an inline `<span>`, which is what
     * "番茄返回了不支持的正文格式" reported in issue #11. Now:
     *  - legitimate HTML is parsed (paragraphs, `<br>` line breaks, inline spans, illustrations);
     *  - illustrations become [NovelPart.Image] so the EPUB keeps them instead of dropping the
     *    chapter;
     *  - only genuinely unsupported or non-public content (font-obfuscated `<canvas>`/glyph
     *    private-use characters, script/iframe payloads, login/purchase stubs, broken encoding)
     *    aborts the chapter;
     *  - an abnormal API answer (missing `content`, error text, HTML error page, empty payload)
     *    raises a network/parse error that the download retry policy understands, instead of
     *    being misreported as a format problem.
     */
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
        // Some gateway builds HTML-escape the body once more (`&lt;p&gt;正文&lt;/p&gt;`). Detect it
        // instead of shipping a chapter whose text is literal markup.
        val decoded = SourceBodyNormalizer.decodeBodyEntities(html)
        // 张老师网关返回的番茄插图仍是未替换的模板（src="{{image_domain}}{...}"）；原样解析会被
        // 补成站内假图并当作真插图去下载，整本下载会在抓图时 404 失败。占位图无法还原签名地址，直接丢弃。
        val withoutPlaceholders = PLACEHOLDER_IMAGE.replace(decoded, "")
        // A base URI is required: every illustration is resolved against it, and a bare
        // parseBodyFragment() would make absUrl() return "" for otherwise valid URLs.
        val doc = Jsoup.parseBodyFragment(withoutPlaceholders, BASE_URL)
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
            throw com.example.source.SourceException.ParseError(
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
