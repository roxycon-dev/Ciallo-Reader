package com.example.source.impl

import com.example.i18n.tr

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.source.AuthenticationState
import com.example.source.ComicChapter
import com.example.source.ComicInfo
import com.example.source.ComicSource
import com.example.source.DetailLink
import com.example.source.DownloadInfo
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.SourceResponse
import com.example.source.readSourceText
import com.example.source.executeCancellable
import com.example.source.js.JsSourceProxy
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.discover.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * The API and legacy HTML catalogue use distinct IDs. An external chapter belongs
 * at its publisher: expose its validated link instead of treating it as a file.
 */
class MangaDexSource(
    private val client: OkHttpClient = defaultClient,
    context: Context? = null,
    private val managedRoutes: () -> ManagedMangaDexRoutes? = {
        ManagedSourceCatalogRegistry.currentNativeComic("mangadex")?.mangaDexRoutes
    },
) : ComicSource {

    private fun routes(): ManagedMangaDexRoutes = managedRoutes() ?: ManagedMangaDexRoutes.DEFAULT

    private val http = context?.let {
        JsSourceProxy.failoverClient(it.applicationContext, client)
    } ?: client

    // JSON requests stay on the user's selected transport, without the legacy
    // website challenge handler or redirects to a non-API landing page.
    private val api = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS).build()

    override val id: String = "mangadex"
    override val name: String = "MangaDex 漫画"
    @Volatile private var discoverTagCache: Pair<String, List<DiscoverNativeCategory>>? = null
    override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> = withContext(Dispatchers.IO) {
        val tagsPath = routes().tagsPath
        var discoverTags = discoverTagCache?.takeIf { it.first == tagsPath }?.second
        if (discoverTags == null) {
            try {
                val tags = apiGet("$OFFICIAL_API$tagsPath").optJSONArray("data")
                    ?: throw SourceException.ParseError(tr("MangaDex 标签列表异常"))
                val categories = (0 until tags.length()).mapNotNull { i ->
                    val tag = tags.optJSONObject(i) ?: return@mapNotNull null
                    val uuid = tag.optString("id").takeIf { TAG_ID.matches(it) } ?: return@mapNotNull null
                    val attributes = tag.optJSONObject("attributes") ?: return@mapNotNull null
                    val label = officialText(attributes.optJSONObject("name")) ?: return@mapNotNull null
                    DiscoverNativeCategory("md:tag:$uuid", label, attributes.optString("group"))
                }.distinctBy { it.id }
                if (categories.isEmpty()) throw SourceException.ParseError(tr("MangaDex 未返回有效标签"))
                discoverTags = categories
                discoverTagCache = tagsPath to categories
            } catch (e: CancellationException) { throw e }
            catch (e: SourceException) {
                if (resolveDynamic) return@withContext SourceResult.Error(e)
            } catch (e: IOException) {
                if (resolveDynamic) return@withContext SourceResult.Error(SourceException.NetworkError(tr("MangaDex 分类连接失败"), e))
            }
        }
        SourceResult.Success(DiscoverCatalog(feeds = listOf(DiscoverFeed("md:latest", "最新更新", "updates"), DiscoverFeed("md:popular", "热门排行", "ranking"),
            DiscoverFeed("md:new", "新作排行", "ranking"), DiscoverFeed("md:completed", "完结排行", "ranking")),
            categories = discoverTags.orEmpty(), dynamicCategories = discoverTags == null, declared = true, dated = true,
            capabilities = mapOf("updates" to DiscoverDimension.UPDATES.ranges, "ranking" to listOf("热门", "新作", "完结"))))
    }
    override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> = withContext(Dispatchers.IO) {
        fun unsupported() = SourceResult.Success(DiscoverPage(supported = false, notice = "MangaDex 未提供此栏目或分类"))
        val requestedTags = (query.categoryIds + listOfNotNull(query.categoryId)).distinct()
        val tagIds = requestedTags.mapNotNull { tag ->
            tag.takeIf { it.startsWith("md:tag:") }?.removePrefix("md:tag:")?.takeIf {
                TAG_ID.matches(it)
            }
        }
        // Never turn stale category/feed IDs into a different unfiltered list.
        if (tagIds.size != requestedTags.size || query.page !in 1..10_000) return@withContext unsupported()
        val tagBrowse = tagIds.isNotEmpty()
        if (query.feedId != null) {
            val nativeQuery = when (query.feedId) {
                "md:popular" -> query.copy(dimension = DiscoverDimension.RANKING, range = "热门", feedId = null)
                "md:new" -> query.copy(dimension = DiscoverDimension.RANKING, range = "新作", feedId = null)
                "md:completed" -> query.copy(dimension = DiscoverDimension.RANKING, range = "完结", feedId = null)
                "native", "md:latest" -> query.copy(dimension = DiscoverDimension.UPDATES, range = "最新", feedId = null)
                else -> return@withContext unsupported()
            }
            return@withContext when (val response = discover(nativeQuery)) {
                is SourceResult.Error -> response
                is SourceResult.Success -> SourceResult.Success(response.data.copy(native = true,
                    entries = response.data.entries.map { it.copy(native = true, origin = "MangaDex ${nativeQuery.range}") }))
            }
        }
        if (query.dimension !in setOf(DiscoverDimension.UPDATES, DiscoverDimension.RANKING) ||
            query.range !in query.dimension.ranges || query.range == "飙升")
            return@withContext SourceResult.Success(DiscoverPage(supported = false, notice = "MangaDex 未提供此维度数据"))
        try {
            val managed = routes()
            val offset = (query.page - 1) * managed.discoverPageLimit
            if (offset >= 10_000) return@withContext unsupported()
            val limit = minOf(managed.discoverPageLimit, 10_000 - offset)
            val includes = "&includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist"
            val ratings = "&contentRating%5B%5D=safe&contentRating%5B%5D=suggestive" +
                if (query.includeAdult) "&contentRating%5B%5D=erotica&contentRating%5B%5D=pornographic" else ""
            val updates = linkedMapOf<String, Pair<Long?, String>>()
            val response: JSONObject
            val collection: org.json.JSONArray
            if (query.dimension == DiscoverDimension.UPDATES && !tagBrowse) {
                val start = DiscoverEngine.rangeStart(query.range, System.currentTimeMillis()) ?: 0L
                val since = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(start))
                response = apiGet("$OFFICIAL_API${managed.updatesPath}?limit=$limit&offset=$offset&order%5BpublishAt%5D=desc" +
                    "&translatedLanguage%5B%5D=zh&translatedLanguage%5B%5D=zh-hk&translatedLanguage%5B%5D=en" +
                    "&publishAtSince=${URLEncoder.encode(since, "UTF-8")}$ratings")
                val chapters = response.optJSONArray("data")
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("MangaDex 更新列表异常")))
                for (i in 0 until chapters.length()) {
                    val chapter = chapters.optJSONObject(i) ?: continue
                    val attrs = chapter.optJSONObject("attributes") ?: continue
                    if (attrs.optBoolean("isUnavailable")) continue
                    val rels = chapter.optJSONArray("relationships") ?: continue
                    val uuid = (0 until rels.length()).firstNotNullOfOrNull { n -> rels.optJSONObject(n)
                        ?.takeIf { it.optString("type") == "manga" }?.optString("id") } ?: continue
                    val time = DiscoverEngine.parseDate(attrs.optString("publishAt"))
                    if (time == null || time < start || time > System.currentTimeMillis()) continue
                    val title = attrs.optString("title").takeUnless { it.isBlank() || it == "null" }
                    val number = attrs.optString("chapter").takeUnless { it.isBlank() || it == "null" }
                    if (uuid !in updates) updates[uuid] = time to (title ?: number?.let { "第${it}话" } ?: "单话")
                }
                collection = if (updates.isEmpty()) org.json.JSONArray() else apiGet("$OFFICIAL_API${managed.updatesWorkPath}?limit=$limit$includes$ratings&" +
                    updates.keys.joinToString("&") { "ids%5B%5D=$it" }).optJSONArray("data")
                    ?: return@withContext SourceResult.Error(SourceException.NetworkError(tr("MangaDex 作品信息加载失败")))
            } else {
                val order = when {
                    tagBrowse && query.dimension == DiscoverDimension.UPDATES -> "latestUploadedChapter"
                    query.range == "新作" -> "createdAt"
                    else -> "followedCount"
                }
                val status = if (query.range == "完结") "&status%5B%5D=completed" else ""
                val tagsFilter = if (tagBrowse) "&includedTagsMode=OR" + tagIds.joinToString("") { "&includedTags%5B%5D=$it" } else ""
                val browsePath = if (tagBrowse) managed.categoryPath else managed.rankingsPath
                response = apiGet("$OFFICIAL_API$browsePath?limit=$limit&offset=$offset&order%5B$order%5D=desc$includes$ratings$status$tagsFilter$AVAILABLE_CHAPTERS")
                collection = response.optJSONArray("data")
                    ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("MangaDex 榜单数据异常")))
            }
            val entries = (0 until collection.length()).mapNotNull { i ->
                val item = collection.optJSONObject(i) ?: return@mapNotNull null
                val uuid = item.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val attrs = item.optJSONObject("attributes") ?: return@mapNotNull null
                if (query.dimension == DiscoverDimension.UPDATES && !tagBrowse && uuid !in updates) return@mapNotNull null
                val info = officialInfo(attrs).copy(artists = officialCreators(item, "artist"))
                val rels = item.optJSONArray("relationships") ?: org.json.JSONArray()
                val fileName = (0 until rels.length()).firstNotNullOfOrNull { n -> rels.optJSONObject(n)
                    ?.takeIf { it.optString("type") == "cover_art" }?.optJSONObject("attributes")?.optString("fileName") }
                val mainTitle = officialText(attrs.optJSONObject("title")) ?: return@mapNotNull null
                synchronized(officialTitleCache) { officialTitleCache[uuid] = mainTitle
                    if (officialTitleCache.size > 64) officialTitleCache.remove(officialTitleCache.keys.first()) }
                val tags = info.tags + listOfNotNull(attrs.optString("publicationDemographic").takeUnless { it.isBlank() || it == "null" },
                    attrs.optString("contentRating").takeIf { it in setOf("erotica", "pornographic") })
                DiscoverEntry(SearchBook("mdapi:$uuid", id, displayTitle(attrs) ?: mainTitle, officialCreators(item, "author").joinToString("、"),
                    officialCover(uuid, fileName, managed.coverSize), format = "漫画", comicId = "mdapi:$uuid",
                    comicInfo = info.copy(tags = tags)), updatedAt = updates[uuid]?.first, latestChapter = updates[uuid]?.second,
                    rank = if (!tagBrowse && query.dimension == DiscoverDimension.RANKING) offset + i + 1 else null,
                    native = tagBrowse, origin = if (tagBrowse) tr("分类推荐") else null,
                    nativeOrder = if (query.dimension == DiscoverDimension.UPDATES && !tagBrowse) updates.keys.indexOf(uuid) + offset + 1 else offset + i + 1)
            }
            if (collection.length() > 0 && entries.isEmpty())
                return@withContext SourceResult.Error(SourceException.ParseError(tr("MangaDex 发现条目缺少有效作品信息")))
            SourceResult.Success(DiscoverPage(entries.sortedBy { it.nativeOrder }, offset + response.optInt("limit", limit) < minOf(10_000, response.optInt("total")), native = tagBrowse,
                notice = if (query.dimension == DiscoverDimension.RANKING) "MangaDex 原生${query.range}排行" else null))
        } catch (e: CancellationException) { throw e }
        catch (e: SourceException) { SourceResult.Error(e) }
        catch (e: IOException) { SourceResult.Error(SourceException.NetworkError(tr("MangaDex 发现连接失败"), e)) }
        catch (e: Exception) { SourceResult.Error(SourceException.Unknown("MangaDex 发现加载失败：${e.message}", e)) }
    }
    override suspend fun getShareUrl(bookId: String): String = officialUuid(bookId)?.let {
        "https://mangadex.org/title/${Uri.encode(it)}"
    } ?: "$BASE/manga/${Uri.encode(bookId)}"
    override val capabilities: SourceCapabilities = SourceCapabilities(
        supportSearch = true,
        // Hosted chapters use ComicDownloadManager. External entries are not
        // downloadable, and getDownloadInfo does not provide a whole-book file.
        supportDownload = true,
        supportComic = true,
        environmentOnly = false
    )

    companion object {
        private const val TAG = "MangaDex"
        private val TAG_ID = Regex("[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}")
        private val COVER_FILE_NAME = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,159}")
        private val API_GATE = Regex("""(?i)captcha|verification|challenge-platform|access denied|forbidden|sign in|login|人机验证|请登录|访问受限""")
        private const val BASE = "https://mangadex.live"
        private const val REFERER = "https://mangadex.live/"
        /** 第九轮：官方 API（title 搜索覆盖 altTitles 中文别名；镜像站搜索只匹配主标题） */
        private const val OFFICIAL_API = "https://api.mangadex.org"
        // Filter out records with no translations without hiding works that
        // only have a different language or incomplete Chinese coverage.
        private const val AVAILABLE_CHAPTERS = "&hasAvailableChapters=true"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        private val defaultClient get() = com.example.source.SharedHttpTransport.builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun search(keyword: String): SourceResult<List<SearchBook>> =
        withContext(Dispatchers.IO) {
            try {
                val query = keyword.trim()
                if (query.isEmpty()) return@withContext SourceResult.Success(emptyList())
                // Preserve the literal query. The opt-in keyword index expands alternate
                // spellings independently, so its dispatch history matches actual requests.
                val books = searchOfficialApi(query).distinctBy { it.id }
                Log.i(TAG, "search returned ${books.size} books")
                SourceResult.Success(books)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                Log.e(TAG, "search failed: ${e.message}", e)
                SourceResult.Error(e)
            } catch (e: IOException) {
                Log.e(TAG, "search io error: ${e.message}", e)
                SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
            } catch (e: Exception) {
                Log.e(TAG, "search unexpected: ${e.message}", e)
                SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
            }
        }

    private inline fun <T> lookup(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun normalizeTitle(t: String): String =
        t.lowercase().replace(Regex("[\\s＆&！!？?，,。·・:：\\-—～~]"), "")

    private fun officialCover(id: String, file: String?, size: Int): String? =
        file?.takeIf { TAG_ID.matches(id) && COVER_FILE_NAME.matches(it) && it != "null" }
            ?.let { "https://uploads.mangadex.org/covers/$id/$it.$size.jpg" }

    /** 镜像站 HTML 搜索（原实现抽出，行为不变） */
    private fun searchMirror(encoded: String): List<SearchBook> {
        val doc = Jsoup.parse(getHtml("$BASE/search?q=$encoded"))
        val books = mutableListOf<SearchBook>()
        for (unit in doc.select("div.unit")) {
            val link = unit.selectFirst("a[href^=/manga/]") ?: continue
            val slug = link.attr("href").trim('/').removePrefix("manga/")
            if (slug.isBlank()) continue
            val title = link.attr("title").ifBlank { link.text() }.trim()
            val img = unit.selectFirst("img[src]") ?: unit.selectFirst("img[data-src]")
            val cover = img?.let {
                DetailLink.resolve(it.attr("data-src").ifBlank { it.attr("src") }, REFERER)
            }
            val langCode = unit.selectFirst(".content li a[href^=/read/]")?.attr("href")
                ?.trim('/')?.split('/')?.getOrNull(2)
            books.add(
                SearchBook(
                    id = slug,
                    sourceId = id,
                    title = title.ifBlank { "未知书名" },
                    author = "",
                    cover = cover?.replace(".256.jpg", ".512.jpg"),
                    format = "漫画",
                    language = langCode?.let { languageLabel(it) }
                )
            )
        }
        return books.distinctBy { it.id }
    }

    /**
     * 官方 API 搜索（api.mangadex.org）：title 参数覆盖 altTitles，
     * 仅官方空列表表示未匹配；不把错误页交给镜像搜索，也不泄露原词。
     * 结果 id 带 "mdapi:" 前缀，getDetail/getChapters/getChapterImages 据此分派。
     */
    private suspend fun searchOfficialApi(keyword: String): List<SearchBook> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val managed = routes()
        val url = "$OFFICIAL_API${managed.searchPath}?${managed.searchKey}=$encoded&limit=${managed.searchLimit}" +
            "&contentRating%5B%5D=safe&contentRating%5B%5D=suggestive" +
            "&includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist&order%5Brelevance%5D=desc$AVAILABLE_CHAPTERS"
        return apiGet(url).let { root ->
            val data = root.optJSONArray("data") ?: throw SourceException.ParseError(tr("MangaDex 未返回搜索列表"))
            val out = ArrayList<SearchBook>(data.length())
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val uuid = item.optString("id")
                if (uuid.isBlank()) continue
                val attrs = item.optJSONObject("attributes") ?: continue
                val mainTitle = officialText(attrs.optJSONObject("title")) ?: continue
                val displayTitle = displayTitle(attrs) ?: continue
                // cover：includes[] 里的 cover_art 关系 → 文件名拼官方 CDN URL
                var cover: String? = null
                val rels = item.optJSONArray("relationships")
                if (rels != null) {
                    for (k in 0 until rels.length()) {
                        val rel = rels.optJSONObject(k) ?: continue
                        if (rel.optString("type") == "cover_art") {
                            val fileName = rel.optJSONObject("attributes")?.optString("fileName")
                            if (!fileName.isNullOrBlank()) {
                                cover = officialCover(uuid, fileName, managed.coverSize)
                            }
                            break
                        }
                    }
                }
                // 记录 uuid→主标题（罗马音/英文），供官方章节无图时回退镜像搜索
                if (mainTitle.isNotBlank()) {
                    synchronized(officialTitleCache) {
                        officialTitleCache[uuid] = mainTitle
                        if (officialTitleCache.size > 64) {
                            officialTitleCache.remove(officialTitleCache.keys.first())
                        }
                    }
                }
                out.add(
                    SearchBook(
                        id = "mdapi:$uuid",
                        comicId = "mdapi:$uuid",
                        sourceId = id,
                        title = displayTitle,
                        author = officialCreators(item, "author").joinToString("、"),
                        cover = cover,
                        format = "漫画",
                        comicInfo = officialInfo(attrs).copy(artists = officialCreators(item, "artist")),
                        description = officialText(attrs.optJSONObject("description")),
                    )
                )
            }
            if (data.length() > 0 && out.isEmpty()) throw SourceException.ParseError(tr("MangaDex 搜索条目缺少标题或编号"))
            out
        }
    }

    /** Keep the same title from search through the detail screen and offline shelf. */
    private fun displayTitle(attrs: JSONObject): String? {
        val aliases = attrs.optJSONArray("altTitles")
        for (key in listOf("zh-hans", "zh", "zh-hk", "zh-tw")) {
            val main = attrs.optJSONObject("title")?.optString(key)
            if (!main.isNullOrBlank() && main != "null") return main
            for (index in 0 until (aliases?.length() ?: 0)) {
                val name = aliases?.optJSONObject(index)?.optString(key)
                if (!name.isNullOrBlank() && name != "null") return name
            }
        }
        return officialText(attrs.optJSONObject("title"))
    }
    private fun officialText(values: JSONObject?): String? = values?.let { obj ->
        listOf("zh-hans", "zh", "zh-hk", "en", "ja").firstNotNullOfOrNull { key ->
            obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
        } ?: obj.keys().asSequence().map { obj.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" }
    }

    private fun officialCreators(item: JSONObject, type: String): List<String> {
        val relationships = item.optJSONArray("relationships") ?: return emptyList()
        return (0 until relationships.length()).mapNotNull { i ->
            relationships.optJSONObject(i)?.takeIf { it.optString("type") == type }
                ?.optJSONObject("attributes")?.optString("name")?.takeIf { it.isNotBlank() }
        }.distinct()
    }

    private fun officialInfo(attrs: JSONObject?): ComicInfo {
        if (attrs == null) return ComicInfo()
        val titles = mutableListOf<String>()
        fun collect(obj: JSONObject?) { obj?.keys()?.forEach { key ->
            obj.optString(key).takeIf { it.isNotBlank() && it != "null" }?.let(titles::add)
        } }
        collect(attrs.optJSONObject("title"))
        attrs.optJSONArray("altTitles")?.let { array ->
            for (i in 0 until array.length()) collect(array.optJSONObject(i))
        }
        val tags = attrs.optJSONArray("tags")
        return ComicInfo(
            alternateTitles = titles.distinct(),
            tags = if (tags == null) emptyList() else (0 until tags.length()).mapNotNull { i ->
                officialText(tags.optJSONObject(i)?.optJSONObject("attributes")?.optJSONObject("name"))
            },
            status = attrs.optString("status").ifBlank { null },
            originalLanguage = attrs.optString("originalLanguage").ifBlank { null },
            updatedAt = attrs.optString("updatedAt").ifBlank { null },
        )
    }

    private fun officialUuid(bookId: String): String? =
        if (bookId.startsWith("mdapi:")) bookId.removePrefix("mdapi:") else null

    /** 官方条目 uuid → 罗马音/英文主标题（章节无图时按标题回退镜像搜索的桥接表）。
     *  进程内会话缓存，容量极小（近次搜索结果量级）。 */
    private val officialTitleCache = LinkedHashMap<String, String>()

    /** uuid → 镜像站 slug：外链章节回退镜像时避免每章重复"取标题→搜索→匹配"。 */
    private val mirrorSlugCache = LinkedHashMap<String, String>()

    /**
     * 定位作品在镜像站的 slug：先查缓存；未命中时按主标题搜索，
     * 只接受归一化后相同的标题，防止同名角色的同人作品替代原作。
     */
    private suspend fun mirrorSlugFor(uuid: String): String? {
        synchronized(mirrorSlugCache) { mirrorSlugCache[uuid] }?.let { return it }
        val mainTitle = synchronized(officialTitleCache) { officialTitleCache[uuid] }
            ?: routes().let { apiGet("$OFFICIAL_API${it.withId(it.detailPath, uuid)}") }.optJSONObject("data")
                ?.optJSONObject("attributes")?.optJSONObject("title")?.let { titles ->
                    listOf("en", "ja-ro", "ja", "zh-hans", "zh")
                        .firstNotNullOfOrNull { key ->
                            titles.optString(key, "").takeIf { it.isNotBlank() }
                        }
                }
            ?: return null
        val candidates = lookup { searchMirror(URLEncoder.encode(mainTitle, "UTF-8")) }
            .getOrDefault(emptyList())
            .filter { it.id.isNotBlank() && !it.id.startsWith("mdapi:") }
        val target = normalizeTitle(mainTitle)
        val slug = candidates.singleOrNull { normalizeTitle(it.title) == target }?.id ?: return null
        synchronized(mirrorSlugCache) {
            mirrorSlugCache[uuid] = slug
            if (mirrorSlugCache.size > 32) mirrorSlugCache.remove(mirrorSlugCache.keys.first())
        }
        return slug
    }

    private suspend fun apiGet(url: String, workUuid: String? = null, chapterUuid: String? = null): JSONObject {
        // A stale HTML shell sometimes comes back as HTTP 200. Revalidate the same
        // official GET once, never after an access or rate-limit response.
        val request = Request.Builder().url(url)
            .header("User-Agent", "Ciallo-Reader/${com.example.BuildConfig.VERSION_NAME} (Android)")
            .header("Accept", "application/json").build()
        repeat(2) { attempt ->
            val call = if (attempt == 0) request else request.newBuilder()
                .header("Cache-Control", "no-cache").header("Pragma", "no-cache").build()
            api.newCall(call).executeCancellable().use { response ->
                if (MangaDexOfficialRecovery.recognized(
                        response.request.url, response.code, response.header("Location"), response.header("cf-mitigated"),
                    )) throw MangaDexOfficialRecovery.error(workUuid, chapterUuid)
                if (!response.isSuccessful) throw SourceException.NetworkError("MangaDex 官方接口 HTTP ${response.code}")
                val body = response.readSourceText()
                val sample = body.trimStart().take(32768)
                if (sample.startsWith('<') && (SourceResponse.problem(sample) != null || API_GATE.containsMatchIn(sample)))
                    throw SourceException.NetworkError(tr("MangaDex 源站要求验证或拒绝访问，请稍后重试"))
                // A valid JSON body is authoritative even if a gateway mislabeled its MIME type.
                if (attempt == 0 && (sample.startsWith('<') || sample.isEmpty())) return@repeat
                if (sample.startsWith('<')) throw SourceException.NetworkError(tr("MangaDex 官方接口返回网页，请检查网络后重试"))
                val parsed = SourceResponse.jsonObject(body)
                if (parsed.optString("result") == "error" || parsed.has("errors") && parsed.optJSONArray("errors")?.length() != 0)
                    throw SourceException.ParseError(tr("MangaDex 官方接口返回错误"))
                return parsed
            }
        }
        throw SourceException.NetworkError(tr("MangaDex 接口未返回数据"))
    }

    /** 官方章节 id 直接交给 at-home API；章节列表已提供这个 id。 */
    private suspend fun officialChapterImages(chapterId: String, managed: ManagedMangaDexRoutes): List<String> {
        if (!chapterId.matches(Regex("[a-zA-Z0-9_-]+"))) throw SourceException.ParseError(tr("章节标识无效"))
        val atHome = apiGet("$OFFICIAL_API${managed.withId(managed.pagesPath, chapterId)}", chapterUuid = chapterId)
        fun invalid(): Nothing = throw SourceException.ParseError(tr("MangaDex 章节图片不完整"))
        val baseUrl = DetailLink.valid(atHome.optString("baseUrl"))?.trimEnd('/')
            ?.takeIf { it.startsWith("https://") && '?' !in it && '#' !in it } ?: invalid()
        val chapter = atHome.optJSONObject("chapter") ?: invalid()
        val hash = chapter.optString("hash")
        if (hash == "null" || !hash.matches(Regex("[a-zA-Z0-9_-]+"))) invalid()
        val quality = managed.chapterImageQuality
        // The new variant is restricted to an official CDN origin family. It never turns arbitrary
        // URLs (including credentials, local origins or unfamiliar CDN nodes) into new requests.
        if (quality == MangaDexImageQuality.DATA_SAVER) {
            val endpoint = baseUrl.toHttpUrl()
            if (endpoint.host != "uploads.mangadex.org" && !endpoint.host.endsWith(".mangadex.network")) invalid()
        }
        val pages = chapter.optJSONArray(quality.responseKey) ?: invalid()
        if (pages.length() !in 1..2000) invalid()
        val seen = HashSet<String>()
        val validFile = Regex("[a-zA-Z0-9_.-]+")
        return (0 until pages.length()).map { i ->
            val file = pages.opt(i) as? String ?: invalid()
            if (!file.matches(validFile) || file == "." || file == ".." || !seen.add(file)) invalid()
            "$baseUrl/${quality.pathSegment}/$hash/$file"
        }
    }

    private suspend fun officialImagesAvailable(images: List<String>): Boolean {
        val first = images.firstOrNull() ?: return false
        // The at-home API can list files that the image server already returns 404
        // for. Read only a small range before accepting those URLs as a chapter.
        val request = Request.Builder().url(first).header("User-Agent", UA)
            .header("Range", "bytes=0-63").build()
        return api.newCall(request).executeCancellable().use { response ->
            // Only a confirmed missing hosted image qualifies for legacy recovery.
            // Never route a denial, verification, malformed payload or timeout to a mirror.
            if (response.code == 404) return@use false
            if (!response.isSuccessful) throw SourceException.NetworkError("MangaDex 图片 HTTP ${response.code}")
            val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            val prefix = response.peekBody(64).bytes()
            val firstByte = prefix.toString(Charsets.US_ASCII).trimStart().firstOrNull()
            if (prefix.isEmpty() || (type.isNotBlank() && !type.startsWith("image/") &&
                    type != "application/octet-stream") || firstByte == '<' || firstByte == '{' || firstByte == '[') {
                throw SourceException.ParseError(tr("MangaDex 返回的不是正文图片"))
            }
            true
        }
    }

    /** Legacy recovery for a missing hosted file, never publisher-only entries. */
    private suspend fun mirrorFallbackImages(uuid: String, chapterNum: Float): List<String> = lookup {
        val slug = mirrorSlugFor(uuid) ?: return emptyList()
        // 拉镜像章节列表，找同号
        val doc = Jsoup.parse(getHtml("$BASE/manga/$slug"))
        val blocks = doc.select("ul.chapter-list-item")
        var readPath: String? = null
        val preferred = listOf("ZH", "ZH-HK", "ZH-CN", "EN")
        for (block in blocks.sortedBy { b ->
            val idx = preferred.indexOf(b.attr("data-code").uppercase())
            if (idx >= 0) idx else 10
        }) {
            val code = block.attr("data-code").uppercase()
            val lang = code.lowercase()
            val hit = block.select("li.item[data-number]").firstOrNull {
                it.attr("data-number").trim().toFloatOrNull() == chapterNum
            }?.selectFirst("a[href^=/read/]")?.attr("href")?.trim('/')
            if (!hit.isNullOrBlank()) {
                readPath = hit
                break
            }
            var offset = block.attr("data-offset").toIntOrNull() ?: 0
            var hasMore = block.attr("data-has-more") == "true"
            var guard = 0
            while (hasMore && guard < 40) {
                val batchDoc = Jsoup.parse(
                    getHtml("$BASE/manga/$slug/chapters?lang=$code&offset=$offset", xhr = true)
                )
                val meta = batchDoc.selectFirst("span.chapter-batch-meta")
                val hit2 = batchDoc.select("li.item[data-number]").firstOrNull {
                    it.attr("data-number").trim().toFloatOrNull() == chapterNum
                }?.selectFirst("a[href^=/read/]")?.attr("href")?.trim('/')
                if (!hit2.isNullOrBlank()) {
                    readPath = hit2
                    break
                }
                hasMore = meta?.attr("data-has-more") == "true"
                offset = meta?.attr("data-next-offset")?.toIntOrNull() ?: (offset + 1)
                guard++
            }
            if (readPath != null) break
        }
        if (readPath.isNullOrBlank() || !readPath.startsWith("read/$slug/")) return emptyList()
        mirrorPages(Jsoup.parse(getHtml("$BASE/$readPath", referer = true)))
    }.getOrDefault(emptyList())

    private fun mirrorPages(doc: Document): List<String> = doc.select("img[data-src], img[src]")
        .mapNotNull { image ->
            val src = image.attr("data-src").ifBlank { image.attr("src") }
            DetailLink.resolve(src, REFERER)?.takeIf {
                java.net.URI(it).path.orEmpty().contains("/chapter/")
            }
        }.distinct()

    override suspend fun getDetail(bookId: String): SourceResult<SearchBook> =
        withContext(Dispatchers.IO) {
            try {
                // 第九轮：官方 API 条目（mdapi:<uuid>）走官方详情
                val officialId = officialUuid(bookId)
                if (officialId != null) {
                    val uuid = officialId
                    val managed = routes()
                    val json = apiGet(
                        "$OFFICIAL_API${managed.withId(managed.detailPath, uuid)}?includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist",
                        workUuid = uuid,
                    )
                    val item = json.optJSONObject("data")
                        ?: return@withContext SourceResult.Error(SourceException.ParseError(tr("作品不存在")))
                    if (item.optString("id", uuid) != uuid) throw SourceException.ParseError(tr("源站返回了其他作品"))
                    val attrs = item.optJSONObject("attributes")
                        ?: throw SourceException.ParseError(tr("作品详情不完整"))
                    val title = displayTitle(attrs) ?: throw SourceException.ParseError(tr("作品标题缺失"))
                    var cover: String? = null
                    val rels = item.optJSONArray("relationships")
                    if (rels != null) {
                        for (k in 0 until rels.length()) {
                            val rel = rels.optJSONObject(k) ?: continue
                            if (rel.optString("type") == "cover_art") {
                                val fileName = rel.optJSONObject("attributes")?.optString("fileName")
                                if (!fileName.isNullOrBlank()) {
                                    cover = officialCover(uuid, fileName, managed.coverSize)
                                }
                                break
                            }
                        }
                    }
                    return@withContext SourceResult.Success(
                        SearchBook(
                            id = bookId,
                            comicId = bookId,
                            sourceId = id,
                            title = title,
                            author = officialCreators(item, "author").joinToString("、"),
                            cover = cover,
                            format = "漫画",
                            description = officialText(attrs?.optJSONObject("description")),
                            comicInfo = officialInfo(attrs).copy(artists = officialCreators(item, "artist")),
                        )
                    )
                }
                val doc = Jsoup.parse(getHtml("$BASE/manga/$bookId"))
                val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf(String::isNotEmpty)
                    ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()?.takeIf(String::isNotEmpty)
                    ?: throw SourceException.ParseError(tr("作品标题缺失"))
                val cover = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim()
                    ?: doc.selectFirst("img[src*=cover]")?.attr("src")?.trim()
                val author = parseJsonLdAuthor(doc)
                SourceResult.Success(
                    SearchBook(
                        id = bookId,
                        sourceId = id,
                        title = title,
                        author = author,
                        description = doc.selectFirst("meta[name=description]")?.attr("content")?.takeIf { it.isNotBlank() },
                        cover = DetailLink.resolve(cover, REFERER)?.replace(".256.jpg", ".512.jpg"),
                        format = "漫画"
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                Log.e(TAG, "detail failed: ${e.message}", e)
                SourceResult.Error(e)
            } catch (e: IOException) {
                Log.e(TAG, "detail io error: ${e.message}", e)
                SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
            } catch (e: Exception) {
                Log.e(TAG, "detail unexpected: ${e.message}", e)
                SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
            }
        }

    private data class Edition(val chapter: ComicChapter, val priority: Int, val number: Float?)

    private suspend fun officialChapters(officialId: String): List<ComicChapter> {
        val rows = ArrayList<Edition>()
        val seen = HashSet<String>()
        var offset = 0
        var expected: Int? = null
        fun incomplete(): Nothing = throw SourceException.ParseError(tr("MangaDex 目录不完整，请稍后重试"))
        val managed = routes()
        val pageSize = managed.catalogPageLimit
        val feedPath = managed.withId(managed.catalogPath, officialId)
        do {
            val feed = apiGet(
                "$OFFICIAL_API$feedPath?order%5Bchapter%5D=asc&limit=$pageSize&offset=$offset" +
                    "&contentRating%5B%5D=safe&contentRating%5B%5D=suggestive&contentRating%5B%5D=erotica",
                workUuid = officialId,
            )
            val data = feed.optJSONArray("data") ?: incomplete()
            val total = feed.optInt("total", offset + data.length())
            if (total !in 0..10_000 || (expected != null && expected != total) ||
                feed.optInt("offset", offset) != offset || data.length() > pageSize ||
                offset + data.length() > total || (data.length() == 0 && offset < total)) incomplete()
            expected = total
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: incomplete()
                val attrs = item.optJSONObject("attributes") ?: incomplete()
                val chapterId = item.optString("id")
                if (chapterId.isBlank() || chapterId == "null" || !seen.add(chapterId)) incomplete()
                val rels = item.optJSONArray("relationships")
                if (rels != null) for (index in 0 until rels.length()) {
                    val rel = rels.optJSONObject(index) ?: continue
                    if (rel.optString("type") == "manga" && rel.optString("id") != officialId) incomplete()
                }
                if (attrs.optBoolean("isUnavailable")) continue
                val external = attrs.optString("externalUrl").trim().takeUnless { it.isBlank() || it == "null" }
                val externalUrl = DetailLink.valid(external)
                // Do not expose a publisher-only chapter as a hosted file, even
                // when its URL is malformed or the CDN has no pages for it.
                if (external != null && externalUrl == null) continue
                if (external == null && !attrs.isNull("pages") && attrs.optInt("pages") <= 0) continue
                val number = attrs.optString("chapter").toFloatOrNull()?.takeIf { it.isFinite() }
                val key = number ?: (offset + i).toFloat()
                val label = when {
                    number == null -> "单话"
                    key == key.toLong().toFloat() -> "第${key.toLong()}话"
                    else -> "第$key 话"
                }
                val chapter = ComicChapter(
                    id = "mdapich:$officialId:$chapterId:$key",
                    title = attrs.optString("title").trim().takeUnless { it.isBlank() || it == "null" } ?: label,
                    volume = attrs.optString("volume").trim().takeUnless { it.isBlank() || it == "null" },
                    order = key, external = externalUrl != null, externalUrl = externalUrl
                )
                val languageRank = when (attrs.optString("translatedLanguage").lowercase()) {
                    "zh", "zh-hans" -> 0
                    "zh-hk", "zh-tw" -> 1
                    "en" -> 2
                    else -> 3
                }
                rows += Edition(chapter, languageRank + if (chapter.external) 10 else 0, number)
            }
            offset += data.length()
        } while (offset < total)
        if (rows.isEmpty()) throw SourceException.ParseError(tr("MangaDex 当前没有可用章节"))

        // Some series restart numbering each volume. Never collapse distinct
        // volumes, but allow translations without a volume to match one unique volume.
        val volumes = rows.filter { it.number != null }.groupBy { it.number }
            .mapValues { (_, values) -> values.mapNotNull { it.chapter.volume }.distinct() }
        val preferred = linkedMapOf<Pair<String?, Float>, Edition>()
        val chapters = ArrayList<ComicChapter>()
        for (row in rows) {
            val number = row.number
            if (number == null) {
                chapters.add(row.chapter)
                continue
            }
            val volume = row.chapter.volume ?: volumes[number]?.singleOrNull()
            val key = volume to number
            if ((preferred[key]?.priority ?: Int.MAX_VALUE) > row.priority) preferred[key] = row
        }
        chapters.addAll(preferred.values.map { it.chapter })
        return if (volumes.values.any { it.size > 1 }) {
            chapters.sortedWith(compareBy<ComicChapter> { it.volume?.toFloatOrNull() ?: Float.MAX_VALUE }
                .thenBy { it.volume }.thenBy { it.order })
        } else chapters.sortedBy { it.order }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<ComicChapter>> =
        withContext(Dispatchers.IO) {
            try {
                // 第九轮：官方 API 条目——章节列表按官方 feed 拉取（中→英优先）
                val officialId = officialUuid(bookId)
                if (officialId != null) {
                    val chapters = officialChapters(officialId)
                    Log.i(TAG, "official chapters for $officialId -> ${chapters.size}")
                    return@withContext SourceResult.Success(chapters)
                }
                val blocks = Jsoup.parse(getHtml("$BASE/manga/$bookId")).select("ul.chapter-list-item")
                if (blocks.isEmpty()) {
                    return@withContext SourceResult.Error(SourceException.ParseError(tr("MangaDex 未返回章节目录")))
                }

                // 语言优先级：中 > 英 > 其余按章节数从多到少
                val preferred = listOf("ZH", "ZH-HK", "ZH-CN", "EN")
                val orderedBlocks = blocks.sortedBy { block ->
                    val idx = preferred.indexOf(block.attr("data-code").uppercase())
                    if (idx >= 0) idx else 10
                }

                val byNumber = LinkedHashMap<Float, ComicChapter>()
                var batchRequests = 0

                for (block in orderedBlocks) {
                    val code = block.attr("data-code").uppercase()
                    val lang = code.lowercase()
                    collectItems(block, bookId, code, byNumber)

                    var offset = block.attr("data-offset").toIntOrNull() ?: 0
                    var hasMore = block.attr("data-has-more") == "true"
                    var guard = 0
                    while (hasMore && guard < 60 && batchRequests < 80) {
                        val batchHtml = getHtml(
                            "$BASE/manga/$bookId/chapters?lang=$code&offset=$offset",
                            xhr = true
                        )
                        val batchDoc = Jsoup.parse(batchHtml)
                        val meta = batchDoc.selectFirst("span.chapter-batch-meta")
                        hasMore = meta?.attr("data-has-more") == "true"
                        offset = meta?.attr("data-next-offset")?.toIntOrNull() ?: (offset + 1)
                        collectItems(batchDoc, bookId, code, byNumber)
                        guard++
                        batchRequests++
                        if (lang.isBlank()) break
                    }
                }

                val chapters = byNumber.values.sortedBy { it.order }
                if (chapters.isEmpty()) throw SourceException.ParseError(tr("MangaDex 未返回章节目录"))
                Log.i(TAG, "chapters for $bookId -> ${chapters.size}")
                SourceResult.Success(chapters)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                Log.e(TAG, "chapters failed: ${e.message}", e)
                SourceResult.Error(e)
            } catch (e: IOException) {
                Log.e(TAG, "chapters io error: ${e.message}", e)
                SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
            } catch (e: Exception) {
                Log.e(TAG, "chapters unexpected: ${e.message}", e)
                SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
            }
        }

    override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
        withContext(Dispatchers.IO) {
            try {
                // Only a 404 for a listed hosted file can use legacy recovery.
                if (chapterId.startsWith("mdapich:")) {
                    val parts = chapterId.removePrefix("mdapich:").split(':')
                    // 旧版 ID 只有章节 UUID；新版同时携带作品 UUID，便于核对缺图章节。
                    val mangaUuid = parts.getOrNull(0).takeIf { parts.size >= 3 }
                    val chapterUuid = parts.getOrNull(if (mangaUuid == null) 0 else 1).orEmpty()
                    val chapterNum = parts.getOrNull(if (mangaUuid == null) 1 else 2)?.toFloatOrNull()
                    val managed = routes()
                    val images = officialChapterImages(chapterUuid, managed)
                    Log.i(TAG, "official chapter images $chapterUuid -> ${images.size}")
                    if (officialImagesAvailable(images)) {
                        return@withContext SourceResult.Success(images)
                    }
                    if (managed.chapterImageQuality != MangaDexImageQuality.ORIGINAL) {
                        throw SourceException.NetworkError(tr("MangaDex 所选画质的官方图片不存在"))
                    }
                    // The chapter can become external or unavailable after the
                    // catalogue is cached. Revalidate identity and access for every
                    // ID format before attempting a missing-file recovery.
                    val metadata = apiGet("$OFFICIAL_API${managed.withId(managed.chapterPath, chapterUuid)}", chapterUuid = chapterUuid)
                        .optJSONObject("data")
                        ?: throw SourceException.ParseError(tr("无法确认章节状态，请刷新目录"))
                    val attrs = metadata.optJSONObject("attributes")
                        ?: throw SourceException.ParseError(tr("无法确认章节状态，请刷新目录"))
                    val external = attrs.optString("externalUrl").trim()
                    if (attrs.optBoolean("isUnavailable") || (external.isNotBlank() && external != "null") ||
                        (!attrs.isNull("pages") && attrs.optInt("pages") <= 0)) {
                        throw SourceException.ParseError(tr("该章节需在源站阅读"))
                    }
                    val mangaId = metadata.optJSONArray("relationships")?.let { rels ->
                        (0 until rels.length()).firstNotNullOfOrNull { i ->
                            rels.optJSONObject(i)?.takeIf { it.optString("type") == "manga" }?.optString("id")
                        }
                    }
                    val number = attrs.optString("chapter").toFloatOrNull()
                    if (mangaId.isNullOrBlank() || number == null || !number.isFinite() ||
                        (mangaUuid != null && mangaUuid != mangaId) || (chapterNum != null && chapterNum != number) ||
                        metadata.optString("id", chapterUuid) != chapterUuid) {
                        throw SourceException.ParseError(tr("源站章节已变化，请刷新目录"))
                    }
                    val fallback = mirrorFallbackImages(mangaId, number)
                    Log.i(TAG, "mirror fallback for $chapterUuid ch$chapterNum -> ${fallback.size}")
                    return@withContext if (fallback.isEmpty()) {
                        SourceResult.Error(
                            SourceException.ParseError(tr("该章节官方图片不可用，镜像站也未找到同作品、同章节的图片"))
                        )
                    } else {
                        SourceResult.Success(fallback)
                    }
                }
                val path = chapterId.trim('/')
                if (!path.startsWith("read/")) {
                    return@withContext SourceResult.Error(SourceException.ParseError(tr("章节标识无效")))
                }
                val doc = Jsoup.parse(getHtml("$BASE/$path", referer = true))
                val images = mirrorPages(doc)
                Log.i(TAG, "chapter images $chapterId -> ${images.size}")
                if (images.isEmpty()) {
                    SourceResult.Error(SourceException.ParseError(tr("该章节没有可读取的图片")))
                } else {
                    SourceResult.Success(images)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                Log.e(TAG, "chapter images failed: ${e.message}", e)
                SourceResult.Error(e)
            } catch (e: IOException) {
                Log.e(TAG, "chapter images io error: ${e.message}", e)
                SourceResult.Error(SourceException.NetworkError("网络连接错误: ${e.message}", e))
            } catch (e: Exception) {
                Log.e(TAG, "chapter images unexpected: ${e.message}", e)
                SourceResult.Error(SourceException.Unknown("未知错误: ${e.message}", e))
            }
        }

    override suspend fun getDownloadInfo(bookId: String): SourceResult<DownloadInfo> =
        SourceResult.Error(SourceException.ParseError(tr("漫画源按章节在线阅读/下载，不支持单文件下载")))

    private fun coverHeadersFor(url: String): Map<String, String> {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()
        val official = host == "mangadex.org" || host.endsWith(".mangadex.org") ||
            host == "mangadex.network" || host.endsWith(".mangadex.network")
        return if (official) {
            // uploads.mangadex.org serves an HTML bot-challenge to generic browser User-Agents,
            // whereas the app User-Agent receives the raw JPEG cover directly.
            mapOf("User-Agent" to "Ciallo-Reader/${com.example.BuildConfig.VERSION_NAME} (Android)")
        } else {
            mapOf("User-Agent" to UA, "Referer" to REFERER)
        }
    }

    override fun peekCoverRequest(coverUrl: String): com.example.source.CoverRequest? {
        val normalized = com.example.source.normalizeCoverUrl(coverUrl)
        if (normalized.isEmpty()) return null
        return com.example.source.CoverRequest(normalized, coverHeadersFor(normalized))
    }

    override suspend fun getCoverHeaders(coverUrl: String): Map<String, String> {
        val normalized = com.example.source.normalizeCoverUrl(coverUrl)
        return coverHeadersFor(normalized.ifEmpty { coverUrl })
    }

    override suspend fun getChapterImageHeaders(
        chapterId: String,
        urls: List<String>
    ): Map<String, Map<String, String>> = urls.associateWith { url ->
        // Official at-home images must not inherit a third-party mirror Referer.
        // Mirror pages and official API chapters can both appear in the same search.
        val uri = runCatching { java.net.URI(url) }.getOrNull()
        val host = uri?.host?.lowercase().orEmpty()
        val official = host == "mangadex.org" || host.endsWith(".mangadex.org") ||
            host == "mangadex.network" || host.endsWith(".mangadex.network") ||
            (chapterId.startsWith("mdapich:") && !uri?.path.orEmpty().startsWith("/chapter/"))
        if (official) mapOf("User-Agent" to UA)
        else mapOf("User-Agent" to UA, "Referer" to REFERER)
    }

    override suspend fun login(credential: LoginCredential): SourceResult<Boolean> =
        SourceResult.Success(false)

    override suspend fun logout() {}

    override suspend fun isLoggedIn(): Boolean = false

    override suspend fun getAuthenticationState(): AuthenticationState =
        AuthenticationState.NotRequired

    private fun collectItems(
        doc: Element,
        slug: String,
        code: String,
        out: LinkedHashMap<Float, ComicChapter>
    ) {
        val lang = code.lowercase()
        for (li in doc.select("li.item[data-number]")) {
            val numStr = li.attr("data-number").trim()
            val num = numStr.toFloatOrNull() ?: continue
            if (out.containsKey(num)) continue
            val a = li.selectFirst("a[href^=/read/]") ?: continue
            val text = a.text().trim()
            val href = a.attr("href").trim('/')
            if (!href.startsWith("read/$slug/")) continue
            out[num] = ComicChapter(
                id = href,
                title = text.ifBlank { "第${numStr}话" },
                order = num
            )
        }
    }

    private fun parseJsonLdAuthor(doc: Document): String {
        for (script in doc.select("script[type=application/ld+json]")) {
            val text = script.html().trim()
            if (!text.contains("\"author\"")) continue
            try {
                val trimmed = text.trim()
                if (trimmed.startsWith("[")) {
                    val arr = org.json.JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optJSONObject("author")?.optString("name")
                        if (!name.isNullOrBlank()) return name
                    }
                } else {
                    val json = JSONObject(trimmed)
                    val name = json.optJSONObject("author")?.optString("name")
                    if (!name.isNullOrBlank()) return name
                }
            } catch (_: Exception) {}
        }
        return ""
    }

    private fun languageLabel(code: String): String = when (code.uppercase()) {
        "ZH", "ZH-HK", "ZH-CN", "ZH-TW" -> tr("中文")
        "EN" -> tr("英文")
        "JA" -> tr("日文")
        "KO" -> tr("韩文")
        "ES" -> tr("西班牙语")
        "PT-BR", "PT" -> tr("葡萄牙语")
        "FR" -> tr("法语")
        "DE" -> tr("德语")
        "RU" -> tr("俄语")
        "IT" -> tr("意大利语")
        "AR" -> tr("阿拉伯语")
        "CA" -> tr("加泰罗尼亚语")
        "TR" -> tr("土耳其语")
        "TH" -> tr("泰语")
        "VI" -> tr("越南语")
        "ID" -> tr("印尼语")
        else -> code.uppercase()
    }

    private fun getHtml(
        url: String,
        xhr: Boolean = false,
        referer: Boolean = false
    ): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        if (referer) builder.header("Referer", REFERER)
        if (xhr) builder.header("X-Requested-With", "XMLHttpRequest")
        val request = builder.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.e(TAG, "HTTP ${response.code} for ${url.take(140)}")
                throw SourceException.NetworkError("MangaDex HTTP ${response.code} @ ${url.take(160)}")
            }
            val html = response.readSourceText()
            SourceResponse.problem(html)?.let { throw SourceException.ParseError(it) }
            return html
        }
    }
}
