package com.example.source.impl

import com.example.source.ComicChapter
import com.example.source.NovelChapterBlock
import com.example.source.NovelChapterContent
import com.example.source.NovelInfo
import com.example.source.SearchBook
import com.example.source.SourceException
import com.example.source.sync.ManagedNativeNovel
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.util.concurrent.ConcurrentHashMap

/**
 * 爱丽丝书屋解析（2026-11 站点重写后）。
 *
 * 站点从 PHP 重写为 Next.js：可达线路（alicesw1/2/4/5/6.homes、www.alicesw.tw）对外是
 * 服务端渲染页面，对内是 /api/v1/… JSON 接口；alicesw.net / alicesw.click / alicesw.club /
 * 爱丽丝.als1007.space 只挂发布页。解析按两套来源实现，JSON 优先、页面兜底：
 *
 *  - 搜索  `/api/v1/search?q=&sort=&page=&page_size=`（sort 省略 = 相关度；latest = 最近更新；
 *          favorites = 收藏序；不带 q 只返回精选，不能当全站目录用）
 *  - 详情  `/api/v1/books/{内部id}`（页面地址是 /books/{book_no}，两个号不同，JSON 里都有）
 *  - 目录  `/api/v1/books/{内部id}/chapters`
 *  - 正文  `/api/v1/chapters/{chapter_no}`，data.content 按 \n 分段，带 can_read / 前后章节号
 *  - 分类  `/api/v1/categories`；分类列表 `/api/v1/books?category_id=&page=`
 *  - 封面  cover_url 是站内路径（/api/v1/media/{hash}），按当前线路补全
 *
 * 作品标识统一用内部 id（纯数字）；章节标识就是 chapter_no（纯数字）。
 * 旧站 PHP 结构的解析已删除——所有可达线路都已是新版（旧实现见 git 历史）。
 */
internal object AliceSwParser {

    private val BOOK_HREF = Regex("""/books/(\d{1,12})""")
    private val EMBEDDED_BOOK_ID = Regex("""\\?"id\\?":(\d{1,12}),\\?"book_no\\?":(\d{1,12})""")
    private val EMBEDDED_BOOK_ID_LONE = Regex("""\\?"bookId\\?":(\d{1,12})""")
    private val INVISIBLE_CHARS = Regex("[\u200B-\u200D\u2060\u2063\uFEFF]")
    private val META_WORD = Regex("""([0-9]+(?:\.[0-9]+)?)万""")
    private val META_STATUS = Regex("""(已完结|连载中|完本)""")
    private val API_DATE = Regex("""(\d{4}-\d{2}-\d{2})""")
    private val CHAPTER_BLOCK_TAGS = setOf(
        "address", "article", "aside", "blockquote", "dd", "details", "dialog", "div", "dl", "dt",
        "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
        "header", "hgroup", "hr", "li", "main", "nav", "ol", "p", "pre", "section", "table", "tbody",
        "td", "tfoot", "th", "thead", "tr", "ul"
    )

    /** 详情/搜索解析出来的 book_no 缓存（id ↔ 页面地址里的公开书号），供分享链接与旧书号回查使用。 */
    private val bookNos = ConcurrentHashMap<String, String>()
    private val internalIds = ConcurrentHashMap<String, String>()

    fun bookNoFor(bookId: String): String? = bookNos[bookId]

    fun internalIdForBookNo(bookNo: String): String? = internalIds[bookNo]

    private fun rememberBookNo(id: String, bookNo: String?) {
        if (!bookNo.isNullOrBlank() && (bookNos.size > 800 || internalIds.size > 800)) {
            bookNos.clear()
            internalIds.clear()
        }
        bookNo?.let {
            bookNos[id] = it
            internalIds[it] = id
        }
    }

    // ---------- JSON（主路径） ----------

    internal class ApiBook(val book: SearchBook, val bookNo: String?)

    /**
     * 搜索条目（/api/v1/search 的 items）、列表条目（/api/v1/books 的 books）与详情
     * （/api/v1/books/{id} 的 data）共用一套字段解析；搜索是扁平 author_name + 字符串
     * tags，列表/详情是 author 对象 + 对象 tags，两种形态都接。
     */
    fun bookFromApi(item: JSONObject, sourceId: String, base: String, categoryOverride: String? = null,
        rules: ManagedNativeNovel? = null): ApiBook? {
        val id = item.optString("id").trim()
        val title = (item.opt(rules?.get("titleKey") ?: "title") as? String).orEmpty().trim()
        if (id.isEmpty() || title.isEmpty()) return null
        val synopsis = (item.opt(rules?.get("detailSynopsisKey") ?: "synopsis") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val category = categoryOverride?.takeIf { it.isNotBlank() }
        val book = SearchBook(
            id = id,
            sourceId = sourceId,
            title = title,
            author = (rules?.get("authorKey")?.let { item.opt(it) as? String } ?: authorOf(item)).ifBlank { "未知作者" },
            cover = coverFromApi(item, base),
            description = synopsis,
            format = "epub",
            language = "中文",
            novelInfo = NovelInfo(
                synopsis = synopsis,
                status = statusOf(item),
                category = category,
                updatedAt = API_DATE.find(item.optString("updated_at"))?.groupValues?.get(1),
                chapterCount = item.optInt("chapter_count", 0).takeIf { it > 0 },
                wordCount = formatWordCount(item.optLong("word_count", 0L)),
                tags = tagsOf(item),
                translation = "中文"
            )
        )
        val bookNo = item.optString("book_no").trim().takeIf { it.isNotEmpty() }
        rememberBookNo(id, bookNo)
        return ApiBook(book, bookNo)
    }

    /** /api/v1/search 的 data.items → 搜索结果。 */
    fun searchFromApi(json: JSONObject, sourceId: String, base: String, rules: ManagedNativeNovel? = null): List<SearchBook> {
        val arr = json.optJSONObject("data")?.optJSONArray(rules?.get("searchListKey") ?: "items")
            ?: throw SourceException.ParseError("爱丽丝书屋搜索接口返回缺少作品列表")
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { bookFromApi(it, sourceId, base, rules = rules) }?.book
        }.also { books ->
            if (arr.length() != 0 && books.isEmpty()) {
                throw SourceException.ParseError("爱丽丝书屋搜索作品列表格式无效")
            }
        }
    }

    /** /api/v1/books 的 data.books → 发现列表。 */
    fun listFromApi(json: JSONObject, sourceId: String, base: String): List<SearchBook> {
        val arr = json.optJSONObject("data")?.optJSONArray("books") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { bookFromApi(it, sourceId, base) }?.book
        }
    }

    /** /api/v1/books/{id} 的 data → 详情；顺带记下 book_no 供分享链接使用。 */
    fun detailFromApi(json: JSONObject, sourceId: String, base: String, rules: ManagedNativeNovel? = null): SearchBook {
        val data = json.optJSONObject("data") ?: throw SourceException.ParseError("爱丽丝书屋详情接口返回缺少数据")
        val category = data.optJSONObject("category")?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
        val parsed = bookFromApi(data, sourceId, base, categoryOverride = category, rules = rules)
            ?: throw SourceException.ParseError("爱丽丝书屋详情缺少作品标识，页面可能已变化")
        return parsed.book
    }

    private val chapterId = Regex("""\d{1,15}""")

    /** chapter_no is an opaque lookup key. Explicit ordering may restart in each volume. */
    fun chaptersFromApi(json: JSONObject, sourceId: String, rules: ManagedNativeNovel? = null): List<ComicChapter> {
        val arr = json.optJSONArray(rules?.get("catalogListKey") ?: "data") ?: return emptyList()
        val rows = (0 until arr.length()).map { i ->
            val row = arr.optJSONObject(i)
            if (row == null || !chapterId.matches(row.optString("chapter_no").trim())) {
                throw SourceException.ParseError("爱丽丝书屋目录第 ${i + 1} 项缺少有效章节编号，请稍后重试")
            }
            row
        }.distinctBy { it.getString("chapter_no").trim() }
        fun volume(row: JSONObject) = row.optString("volume_id", "").trim()
            .takeUnless { it.isEmpty() || it == "null" } ?: row.optString("volume_name", "").trim()
        fun sorted(group: List<JSONObject>): List<JSONObject>? {
            for (key in listOf("sort_order", "chapter_number", "display_number")) {
                val numbers = group.map { it.optDouble(key, Double.NaN) }
                if (numbers.all { it.isFinite() && it >= 0 } && numbers.distinct().size == group.size) {
                    return group.sortedBy { it.getDouble(key) }
                }
            }
            return null
        }
        val groups = rows.groupBy(::volume)
        val ordered = sorted(rows) ?: run {
            val iterators = groups.mapValues { (_, rowsInVolume) -> (sorted(rowsInVolume) ?: rowsInVolume).iterator() }
            rows.map { iterators.getValue(volume(it)).next() }
        }
        val volumeNumbers = ordered.map(::volume).distinct().withIndex().associate { it.value to it.index + 1 }
        return ordered.mapIndexed { i, item ->
            val title = (rules?.get("chapterTitleKey")?.let { item.opt(it) as? String }?.takeIf(String::isNotBlank)
                ?: item.optString("display_title", "").ifBlank { item.optString("title", "") })
                .trim().ifBlank { "第 ${i + 1} 节" }
            ComicChapter(id = item.getString("chapter_no").trim(), title = title, order = (i + 1).toFloat(),
                volume = if (groups.size > 1) item.optString("volume_name", "").ifBlank {
                    "第 ${volumeNumbers.getValue(volume(item))} 卷"
                } else null)
        }
    }

    /**
     * /api/v1/chapters/{no} 的正文 → 阅读器正文（\n\n 分段）。
     * 2026-12 起站点开启 antiBookSource：带 X-Reader-Shield 请求时 data.content 为空，
     * 正文放在 content_encoded + content_nonce，需用同一张读者票据的 token 解开。
     */
    fun chapterTextFromApi(json: JSONObject, readerToken: String? = null, rules: ManagedNativeNovel? = null): String =
        chapterFromApi(json, readerToken, rules, null).text

    fun chapterFromApi(json: JSONObject, readerToken: String?, rules: ManagedNativeNovel?, base: String?): NovelChapterContent {
        val data = json.optJSONObject("data") ?: throw SourceException.ParseError("爱丽丝书屋正文接口返回缺少数据")
        if (data.optString("can_read") == "0" || !data.optBoolean("can_read", true)) {
            throw SourceException.ParseError("该章节未解锁或需要登录后阅读")
        }
        // A renamed field does not grant access. It is used only for an explicitly readable response.
        val reader = rules?.get("readerKey")
        if (reader != null && data.opt("can_read") != true) {
            throw SourceException.ParseError("该章节未解锁或需要登录后阅读")
        }
        val plain = (data.opt(reader ?: "content") as? String).orEmpty()
        val content = if (plain.isNotBlank()) {
            plain
        } else {
            val encoded = data.optString("content_encoded")
            val nonce = data.optString("content_nonce")
            if (encoded.isBlank() || nonce.isBlank()) {
                throw SourceException.ParseError("本章正文为空，可能已下架或需要登录")
            }
            if (readerToken.isNullOrBlank()) {
                throw SourceException.ParseError("爱丽丝书屋缺少读者票据，无法解密正文")
            }
            decodeChapterContent(encoded, nonce, readerToken)
        }
        return chapterContent(content, base)
    }

    // ---------- 读者票据 / 正文解码（站点前端 42014 模块等价实现） ----------

    const val READER_CLIENT_ID = "web-reader-1"
    private const val READER_PROOF_PREFIX = "nb-rtk-v1:"
    private const val READER_PROOF_CHAIN_PREFIX = "nb-rtk-v1#:"
    private const val READER_CONTENT_KEY_PREFIX = "nb-rs-v1:"

    /** FNV-1a 32 位，与站点前端 computeClientProof 保持一致。 */
    internal fun fnv1a32(text: String): Long {
        var hash = 0x811c9dc5L
        for (ch in text) {
            hash = hash xor (ch.code and 0xFF).toLong()
            hash = (hash * 0x01000193L) and 0xFFFFFFFFL
        }
        return hash
    }

    /** POST /api/v1/reader/ticket 的 sig 字段：ts 为秒，nonce 为 16 位十六进制随机串。 */
    fun readerTicketProof(clientId: String, tsSeconds: Long, nonce: String): String {
        val first = fnv1a32("$READER_PROOF_PREFIX$clientId:$tsSeconds:$nonce")
        val firstHex = first.toString(16).padStart(8, '0')
        val second = fnv1a32("$READER_PROOF_CHAIN_PREFIX$nonce:$tsSeconds:$clientId:$firstHex")
        return firstHex + second.toString(16).padStart(8, '0')
    }

    /**
     * content_encoded（base64）→ 明文：站点用 RC4 同构流密码，密钥为
     * "nb-rs-v1:" + content_nonce + ":" + 读者票据 token；握手后再空跑 256 步才开始取密钥流。
     */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    fun decodeChapterContent(encoded: String, nonce: String, token: String): String {
        val data = try {
            kotlin.io.encoding.Base64.decode(encoded.trim())
        } catch (_: Exception) {
            throw SourceException.ParseError("爱丽丝书屋正文数据格式无效")
        }
        val key = "$READER_CONTENT_KEY_PREFIX$nonce:$token".encodeToByteArray()
        return readerStreamXor(data, key).toString(Charsets.UTF_8)
    }

    private fun readerStreamXor(data: ByteArray, key: ByteArray): ByteArray {
        val state = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            val k = if (key.isNotEmpty()) key[i % key.size].toInt() and 0xFF else 0
            j = (j + state[i] + k) and 0xFF
            val tmp = state[i]; state[i] = state[j]; state[j] = tmp
        }
        var a = 0
        j = 0
        repeat(256) {
            a = (a + 1) and 0xFF
            j = (j + state[a]) and 0xFF
            val tmp = state[a]; state[a] = state[j]; state[j] = tmp
        }
        val out = ByteArray(data.size)
        for (i in data.indices) {
            a = (a + 1) and 0xFF
            j = (j + state[a]) and 0xFF
            val tmp = state[a]; state[a] = state[j]; state[j] = tmp
            out[i] = (data[i].toInt() xor state[(state[a] + state[j]) and 0xFF]).toByte()
        }
        return out
    }

    /** /api/v1/categories 的 data → (id, 名称) 列表。 */
    fun categoriesFromApi(json: JSONObject): List<Pair<Int, String>> {
        val arr = json.optJSONArray("data") ?: return emptyList()
        val out = mutableListOf<Pair<Int, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optInt("id", 0)
            val name = item.optString("name").trim()
            if (id > 0 && name.isNotEmpty()) out += id to name
        }
        return out
    }

    // ---------- HTML（兜底路径） ----------

    /**
     * 服务端渲染列表页（/search、/rankings、首页栏目）的卡片：
     * `article.book-feature`，链接 `a.book-feature__link[href="/books/{book_no}"]`。
     * 注意卡片链接用的是公开书号 book_no，与 API 的内部 id 不同。
     */
    fun booksFromHtml(html: String, sourceId: String, base: String, rules: ManagedNativeNovel? = null): List<SearchBook> {
        val doc = Jsoup.parse(html)
        val internalIds = bookIdsFromHtml(html)
        val configuredCards = rules?.get("discoverCards")
        val home = if (configuredCards != null) base.toHttpUrl() else null
        if (home != null) requireManagedNovelOpenPage(doc)
        val books = mutableListOf<SearchBook>()
        for (article in doc.select(configuredCards ?: "article.book-feature")) {
            val link = (if (configuredCards != null) article.managedNode(rules, "discoverLink")
                else article.selectFirst("a.book-feature__link[href]")) ?: continue
            val href = if (home == null) link.attr("href") else {
                if (!managedNovelVisible(article) || !managedNovelVisible(link)) continue
                val target = home.resolve(link.attr("href"))?.takeIf {
                    it.isHttps && it.host == home.host && it.port == home.port && it.username.isEmpty() && it.password.isEmpty()
                } ?: continue
                target.encodedPath.takeIf { BOOK_HREF.matches(it) } ?: continue
            }
            val bookNo = BOOK_HREF.find(href)?.groupValues?.get(1) ?: continue
            // 标题三种来源：卡片 h3 → 无封面占位文案 → 封面图 alt（部分栏目只有图卡片）
            val title = article.managedValue(rules, "discoverTitle")
                ?: if (configuredCards != null) link.text().trim() else article.selectFirst("h3.book-feature__title")?.text()?.trim()
                ?: article.selectFirst(".book-cover span.line-clamp-2")?.text()?.trim()
                ?: article.selectFirst("img[alt]")?.attr("alt")?.trim()
                ?: continue
            if (title.isEmpty()) continue
            val author = (article.managedValue(rules, "discoverAuthor")
                ?: article.selectFirst("p.book-feature__author span[data-zh-skip]")?.text()?.trim()).orEmpty()
            val summary = article.managedValue(rules, "discoverSynopsis")
                ?: article.selectFirst("p.book-feature__summary")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            val meta = article.selectFirst("p.book-feature__meta")?.text()?.trim().orEmpty()
            val tags = article.select("p.book-feature__tags span[title]").eachAttr("title")
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val wordCount = META_WORD.find(meta)?.groupValues?.get(1)?.let { "${it}万" }
            // 卡片只暴露公开书号，但后续详情/目录接口只认内部 id；从页面内嵌数据换回内部 id。
            val id = internalIds[bookNo] ?: bookNo
            rememberBookNo(id, bookNo)
            books += SearchBook(
                id = id,
                sourceId = sourceId,
                title = title,
                author = author.ifBlank { "未知作者" },
                cover = if (configuredCards == null) coverFromHtml(article, base) else null,
                description = summary,
                format = "epub",
                language = "中文",
                novelInfo = NovelInfo(
                    synopsis = summary,
                    status = META_STATUS.find(meta)?.groupValues?.get(1),
                    wordCount = wordCount,
                    tags = tags,
                    translation = "中文"
                )
            )
        }
        return books.distinctBy { it.id }
    }

    /** 页面内嵌 RSC 数据里的 `"id":内部id,"book_no":公开书号` → 公开书号到内部 id 的映射。 */
    fun bookIdsFromHtml(html: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (match in EMBEDDED_BOOK_ID.findAll(html)) {
            out[match.groupValues[2]] = match.groupValues[1]
        }
        return out
    }

    /** 从 /books/{book_no} 页面取内部 id，供旧书架里只存了公开书号的条目回查。 */
    fun internalIdFromHtml(html: String, bookNo: String): String? =
        bookIdsFromHtml(html)[bookNo] ?: EMBEDDED_BOOK_ID_LONE.find(html)?.groupValues?.get(1)

    /** /books/{book_no} 详情页兜底：标题/作者/简介/标签/徽章 + 章节列表（ChapterList）。 */
    fun detailFromHtml(html: String, bookNo: String, sourceId: String, base: String): SearchBook {
        val doc = Jsoup.parse(html)
        val title = doc.selectFirst("h1[data-zh-skip]")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw SourceException.ParseError("爱丽丝书屋未返回作品标题，页面可能已变化")
        val author = doc.select("a[href*=\"search?q=\"]")
            .firstOrNull { it.text().trim().isNotEmpty() && it.attr("href").contains("tag=").not() }
            ?.text()?.trim().orEmpty()
        val synopsis = doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
        val tags = doc.select("a[href*=\"search?tag=\"]").eachText().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val status = doc.select("span[data-tone=completed]").takeIf { it.isNotEmpty() }?.let { "已完结" }
            ?: META_STATUS.find(doc.body().text().take(4000))?.groupValues?.get(1)
        val wordCount = META_WORD.find(doc.body().text().take(4000))?.groupValues?.get(1)?.let { "${it}万" }
        val chapters = chaptersFromHtml(html, sourceId)
        val coverRoot = doc.selectFirst("div[class*=page_cover]") ?: doc.body()
        val internalId = internalIdFromHtml(html, bookNo) ?: bookNo
        rememberBookNo(internalId, bookNo)
        return SearchBook(
            id = internalId,
            sourceId = sourceId,
            title = title,
            author = author.ifBlank { "未知作者" },
            cover = coverFromHtml(coverRoot, base),
            description = synopsis,
            format = "epub",
            language = "中文",
            novelInfo = NovelInfo(
                synopsis = synopsis,
                status = status,
                updatedAt = null,
                chapterCount = chapters.size.takeIf { it > 0 },
                latestChapter = chapters.firstOrNull()?.title,
                wordCount = wordCount,
                tags = tags,
                translation = "中文",
                notice = "支持单章、多选和整本下载。若有缺章，可在在线目录筛选「未下载」，再点「整本下载」补齐。"
            )
        )
    }

    /** 详情页章节列表：`a[data-chapter-row][href="/read/{no}"]`，DOM 顺序即阅读顺序。 */
    fun chaptersFromHtml(html: String, sourceId: String): List<ComicChapter> {
        val doc = Jsoup.parse(html)
        val chapters = mutableListOf<ComicChapter>()
        for (row in doc.select("a[data-chapter-row][href]")) {
            val no = row.attr("data-chapter-row").trim()
            if (!no.matches(Regex("""\d{1,15}"""))) continue
            val title = row.selectFirst("span[class*=ChapterList_title]")?.text()?.trim()
                ?: row.text().trim().ifBlank { "第 ${chapters.size + 1} 节" }
            chapters += ComicChapter(id = no, title = title, order = (chapters.size + 1).toFloat())
        }
        return chapters.distinctBy { it.id }
    }

    /** /read/{no} 兜底：`div[class*=ChapterContent_content]` 内的 `div[data-indent-line]` 段落。 */
    fun chapterTextFromHtml(html: String): String = chapterFromHtml(html, null).text

    fun chapterFromHtml(html: String, base: String?): NovelChapterContent {
        val doc = Jsoup.parse(html)
        val body = doc.selectFirst("div[class*=ChapterContent_content]")
            ?: doc.selectFirst("article[class*=page_article]")
            ?: throw SourceException.BookNotFound
        return chapterContent(body.html(), base)
    }

    private fun chapterContent(content: String, base: String?): NovelChapterContent {
        val decoded = decodeEntities(content)
        val doc = Jsoup.parseBodyFragment(decoded.replace("&", "&amp;"))
        doc.select("script, style, noscript, template").remove()
        val images = mutableMapOf<String, String>()
        val marker = java.util.UUID.randomUUID().toString()
        if (base != null) {
            val origin = base.toHttpUrl()
            for (img in doc.select("img")) {
                val raw = img.attr("data-src").ifBlank { img.attr("src") }.trim()
                if (raw.isEmpty()) continue
                val url = origin.resolve(absolutizeCover(raw, base) ?: raw) ?: continue
                if (url.host != origin.host || url.scheme != origin.scheme || url.port != origin.port ||
                    url.username.isNotEmpty() || url.password.isNotEmpty()) continue
                val key = marker + images.size
                images[key] = url.toString()
                img.replaceWith(TextNode("\n$key\n"))
            }
        }
        val text = StringBuilder()
        appendChapterNode(doc.body(), text)
        val paragraphs = text.toString()
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.replace(INVISIBLE_CHARS, "").replace(Regex("""[\t\f ]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
        if (paragraphs.isEmpty()) throw SourceException.ParseError("本章正文为空，可能已下架或需要登录")
        return NovelChapterContent(paragraphs.filterNot(images::containsKey).joinToString("\n\n"),
            paragraphs.map { line ->
                images[line]?.let { NovelChapterBlock(imageUrl = it) } ?: NovelChapterBlock(text = line)
            })
    }

    private fun decodeEntities(value: String): String {
        var decoded = value
        repeat(2) {
            val next = Parser.unescapeEntities(decoded, false)
            if (next == decoded) return decoded
            decoded = next
        }
        return decoded
    }

    private fun appendChapterNode(node: Node, out: StringBuilder) {
        when (node) {
            is Element -> {
                val tag = node.tagName()
                if (tag == "br") {
                    out.append('\n')
                } else {
                    val block = tag in CHAPTER_BLOCK_TAGS
                    if (block) out.append('\n')
                    for (child in node.childNodes()) appendChapterNode(child, out)
                    if (block) out.append('\n')
                }
            }
            is TextNode -> out.append(node.wholeText)
            else -> Unit
        }
    }

    // ---------- 字段辅助 ----------

    private fun authorOf(item: JSONObject): String = sequence {
        yield(item.optString("author_name"))
        yield(item.optJSONObject("author")?.optString("pen_name"))
        yield(item.optString("original_author"))
    }.filterNot { it.isNullOrBlank() }.firstOrNull()?.trim().orEmpty()

    private fun tagsOf(item: JSONObject): List<String> {
        val arr = item.optJSONArray("tags") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val value = arr.opt(i) ?: continue
            val name = when (value) {
                is String -> value
                is JSONObject -> value.optString("name")
                else -> null
            } ?: continue
            if (name.isNotBlank()) out.add(name.trim())
        }
        return out.distinct()
    }

    /** is_finished 是搜索条目专属；列表/详情用 status=="completed" 判断，"published" 不能编造成连载。 */
    private fun statusOf(item: JSONObject): String? = when {
        item.has("is_finished") -> if (item.optBoolean("is_finished")) "已完结" else "连载中"
        item.optString("status") == "completed" -> "已完结"
        else -> null
    }

    private fun formatWordCount(count: Long): String? = when {
        count <= 0L -> null
        count >= 10000L -> {
            val wan = count / 10000.0
            val text = "%.1f".format(wan).removeSuffix(".0")
            "${text}万"
        }
        else -> count.toString()
    }

    /** cover_url / 页面图片统一补全成当前线路上的绝对地址。 */
    private fun coverFromApi(item: JSONObject, base: String): String? =
        absolutizeCover(item.optString("cover_url"), base)

    private fun coverFromHtml(root: org.jsoup.nodes.Element, base: String): String? {
        val img = root.selectFirst("img[src]") ?: return null
        return absolutizeCover(img.attr("src").trim(), base)
    }

    private fun absolutizeCover(raw: String, base: String): String? {
        if (raw.isBlank()) return null
        return when {
            raw.startsWith("https://") -> raw
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            raw.startsWith("/_next/image?url=") -> {
                // /_next/image?url=%2Fapi%2Fv1%2Fmedia%2F{hash}&w=… → 还原出真实媒体路径
                val decoded = runCatching {
                    raw.substringAfter('?').split('&').firstOrNull { it.startsWith("url=") }
                        ?.substringAfter('=')
                        ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                }.getOrNull()
                absolutizeCover(decoded.orEmpty(), base)
            }
            raw.startsWith("/") -> base + raw
            else -> null
        }
    }

    /** 站内作品标识的合法性（纯数字内部 id 或公开书号）。 */
    fun isBookId(raw: String): Boolean = raw.matches(Regex("""\d{1,12}"""))
}
