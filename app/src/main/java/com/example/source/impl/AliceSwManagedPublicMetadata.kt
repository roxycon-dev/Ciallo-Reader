package com.example.source.impl

import com.example.discover.DiscoverCatalog
import com.example.discover.DiscoverDimension
import com.example.discover.DiscoverEntry
import com.example.discover.DiscoverFeed
import com.example.discover.DiscoverNativeCategory
import com.example.discover.DiscoverPage
import com.example.discover.DiscoverQuery
import com.example.source.SearchBook
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Anonymous listings only. No details, page content, file routes, or access-control handoff. */
internal class AliceSwManagedPublicMetadata(
    private val testClient: OkHttpClient? = null,
    private val hostProvider: suspend () -> String = { AliceSwEndpoints.configuredHosts().first() },
) {
    private data class HostState(val host: String, val home: HttpUrl, val transport: ManagedNativeNovelTransport)
    @Volatile private var currentState: HostState? = null

    private suspend fun state(): HostState {
        val requested = AliceSwEndpoints.canonicalHost(hostProvider())
            ?: AliceSwEndpoints.configuredHosts().first()
        currentState?.takeIf { it.host == requested }?.let { return it }
        val home = "https://$requested/".toHttpUrl()
        return HostState(requested, home, ManagedNativeNovelTransport(setOf(requested), testClient))
            .also { currentState = it }
    }

    private val mutex = Mutex()
    private data class CatalogCache(val host: String, val rules: ManagedNativeNovel, val at: Long, val data: DiscoverCatalog)
    private var cached: CatalogCache? = null

    suspend fun search(query: String, rules: ManagedNativeNovel): List<SearchBook> {
        val keyword = query.trim()
        if (keyword.isBlank()) return emptyList()
        require(keyword.length <= 256) { "Public metadata query is too long" }
        val st = state()
        val url = st.home.newBuilder().encodedPath(SEARCH)
            .addQueryParameter("q", keyword).addQueryParameter("page_size", "20").build()
        val rows = data(st, url).getJSONArray(rules.value("searchListKey", "items"))
        return books(rows, rules.value("searchTitleKey", "title"), rules.value("searchAuthorKey", "author"))
    }

    suspend fun catalog(rules: ManagedNativeNovel): DiscoverCatalog = mutex.withLock {
        val st = state()
        val now = System.currentTimeMillis()
        cached?.takeIf { st.host == it.host && rules == it.rules && now - it.at in 0 until 60_000 }?.let { return@withLock it.data }
        val json = st.transport.json(st.home.newBuilder().encodedPath(CATEGORIES).build())
        val source = json.getJSONArray(rules.value("discoverCategoryListKey", "data"))
        require(source.length() <= 500) { "Public category list is too large" }
        val categories = (0 until source.length()).mapNotNull { i ->
            val item = source.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id")
            val name = plain(item, "name", 80)
            if (!categoryId.matches(id) || name.isEmpty() || !publicMetadataRow(item)) return@mapNotNull null
            DiscoverNativeCategory("cat:$id", name, "分类")
        }.distinctBy { it.id }
        DiscoverCatalog(
            // The old heat-list remains an explicit native route. Listing its descriptor here
            // does not fetch it with this anonymous handler or widen its permissions.
            feeds = listOf(DiscoverFeed(AliceSwDiscover.FEED_HOT, "热度榜", "ranking"),
                DiscoverFeed(AliceSwDiscover.FEED_FAVORITES, "收藏榜", "ranking"),
                DiscoverFeed(AliceSwDiscover.FEED_LATEST, "最近更新", "updates")),
            categories = categories, declared = true, explicit = true,
            capabilities = mapOf("ranking" to listOf("热门", "收藏"), "updates" to listOf("最新")),
        ).also { cached = CatalogCache(st.host, rules, now, it) }
    }

    suspend fun discover(query: DiscoverQuery, rules: ManagedNativeNovel): DiscoverPage {
        val st = state()
        val catalog = catalog(rules)
        val ids = (listOfNotNull(query.categoryId) + query.categoryIds).distinct()
        if (ids.size > 1 || ids.any { key -> catalog.categories.none { it.id == key } }) return unsupported(catalog)
        val section = ids.singleOrNull()?.removePrefix("cat:")
        val sort = when {
            section != null -> null
            query.feedId == "favorites" || (query.feedId == null && query.dimension == DiscoverDimension.RANKING && query.range == "收藏") -> "favorites"
            query.feedId == "latest" || (query.feedId == null && query.dimension == DiscoverDimension.UPDATES) -> "latest"
            else -> return unsupported(catalog)
        }
        require(query.page in 1..250 && query.offset in 0..5_000) { "Invalid public metadata page" }
        val url = listUrl(st.home, query.page, section, sort)
        // Pagination is entirely generated from native method, source and operation; cursor text
        // only confirms that the UI is continuing the exact same query.
        require(query.cursor == null || url.toString() == query.cursor) { "Unexpected public metadata cursor" }
        val result = data(st, url)
        require(result.optInt("page", query.page) == query.page) { "Public list returned the wrong page" }
        val next = if (result.optInt("total_pages", result.optInt("max_page", 1)) > query.page && query.page < 250)
            listUrl(st.home, query.page + 1, section, sort).toString() else null
        val key = rules.value("discoverListKey", if (section != null) "books" else "items")
        val rows = books(result.getJSONArray(key), rules.value("discoverTitleKey", "title"), "author")
        return DiscoverPage(rows.mapIndexed { i, item ->
            DiscoverEntry(item, nativeOrder = query.offset + i, native = true)
        }, hasMore = next != null, nextCursor = next, catalog = catalog, native = true)
    }

    private fun listUrl(home: HttpUrl, page: Int, section: String?, sort: String?): HttpUrl = home.newBuilder()
        .encodedPath(if (section != null) BOOKS else SEARCH)
        .apply {
            if (section != null) addQueryParameter("category_id", section)
            if (sort != null) addQueryParameter("sort", sort)
            addQueryParameter("page_size", "20")
            if (page > 1) addQueryParameter("page", page.toString())
        }.build()

    private suspend fun data(st: HostState, url: HttpUrl): JSONObject = st.transport.json(url).getJSONObject("data")

    private fun books(rows: JSONArray, titleKey: String, authorKey: String): List<SearchBook> {
        require(rows.length() <= 300) { "Public metadata page is too large" }
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            if (!publicMetadataRow(row)) return@mapNotNull null
            val id = row.optString("id")
            val title = plain(row, titleKey, 200)
            if (!bookId.matches(id) || title.isEmpty()) return@mapNotNull null
            SearchBook(id, "alicesw", title, plain(row, authorKey, 150), format = "epub", language = "中文")
        }.distinctBy { it.id }
    }

    private fun publicMetadataRow(row: JSONObject): Boolean =
        !row.optBoolean("private") && !row.optBoolean("restricted") && !row.optBoolean("gated") &&
            !row.optBoolean("requires_login") && !row.optBoolean("age_restricted")

    private fun plain(data: JSONObject, key: String, limit: Int): String =
        (data.opt(key) as? String)?.trim()?.takeIf { value ->
            value.length in 1..limit && value.none { it.code < 32 || it == '<' || it == '>' }
        }.orEmpty()

    private fun unsupported(catalog: DiscoverCatalog) = DiscoverPage(
        supported = false, catalog = catalog, notice = "该栏目没有可验证的公开元数据")

    private companion object {
        const val SEARCH = "/api/v1/search"
        const val BOOKS = "/api/v1/books"
        const val CATEGORIES = "/api/v1/categories"
        val bookId = Regex("[1-9][0-9]{0,11}")
        val categoryId = Regex("[1-9][0-9]{0,8}")
    }
}

/** Only this explicit native operation can be dispatched outside the anonymous profile. */
internal fun aliceSwUsesNativeHeat(query: DiscoverQuery): Boolean =
    query.categoryId == null && query.categoryIds.isEmpty() &&
        (query.feedId == AliceSwDiscover.FEED_HOT ||
            (query.feedId == null && query.dimension == DiscoverDimension.RANKING && query.range == "热门"))

internal fun aliceSwNativeHeatQuery(query: DiscoverQuery): DiscoverQuery {
    require(aliceSwUsesNativeHeat(query))
    return query.copy(feedId = AliceSwDiscover.FEED_HOT, cursor = null)
}
