package com.example.source.impl

import com.example.i18n.tr

import com.example.discover.*
import com.example.source.*
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Public web recommendation, chapter-update and top-book APIs. No per-card detail requests. */
internal class FanqieDiscovery(
    private val home: HttpUrl,
    private val http: OkHttpClient,
    testClient: OkHttpClient? = null,
) {
    private data class CacheKey(val url: HttpUrl, val rules: ManagedNativeNovel?)
    private data class CatalogCache(val at: Long, val rules: ManagedNativeNovel?, val catalog: DiscoverCatalog)
    private val managed by lazy { ManagedNativeNovelTransport(setOf(home.host), testClient) }
    private val mutex = Mutex()
    private val cache = linkedMapOf<CacheKey, Pair<Long, JSONObject>>()
    private var savedCatalog: CatalogCache? = null
    private suspend fun json(path: String, params: Map<String, String> = emptyMap(), fresh: Boolean = false,
        rules: ManagedNativeNovel? = null): JSONObject {
        val actual = rules?.discoverPath(path) ?: path
        val url = home.resolve(actual)!!.newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val key = CacheKey(url, rules)
        return mutex.withLock {
            if (!fresh) {
                cache[key]?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.second?.let { return@withLock it }
            }
            guestNovelIoRetry {
                val request = Request.Builder().url(url).header("Accept", "application/json")
                    .header("Referer", home.toString()).header("User-Agent", "Mozilla/5.0").build()
                val data = if (rules != null) managed.json(url) else http.newCall(request).executeCancellable().use { r ->
                    require(r.isSuccessful && r.request.url.host == home.host && r.request.url.scheme == home.scheme) { tr("番茄发现接口暂时不可用") }
                    SourceResponse.jsonObject(r.readSourceText())
                }
                require(data.optInt("code", 0) == 0) { tr("番茄未返回当前栏目") }
                if (cache.size >= 12) cache.remove(cache.keys.first())
                cache[key] = System.currentTimeMillis() to data
                data
            }
        }
    }
    suspend fun catalog(rules: ManagedNativeNovel? = null): DiscoverCatalog {
        savedCatalog?.takeIf { rules == it.rules && System.currentTimeMillis() - it.at < 300_000 }?.let { return it.catalog }
        // 2026-12 起 /rank/1_1 页面返回 404 且服务端 __INITIAL_STATE__ 里 rankCategoryTypeList 为 null；
        // 分类目录改由前端调用的配置接口下发（纯文本分类名，不经过字形编码）。
        val config = try {
            json("/api/config/list", mapOf("config_key" to "serial_rank_category_list_common"), rules = rules)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        val categories = objects(config?.optJSONObject("data")?.optJSONArray(rules?.get("discoverCategoryListKey") ?: "list")).mapNotNull { item ->
            val id = item.optString("id").trim()
            val name = item.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            val groups = item.optJSONArray("group")
            val names = if (groups == null) emptyList() else (0 until groups.length()).map { groups.optString(it).lowercase() }
            when {
                "male" in names -> DiscoverNativeCategory("1:$id", name, tr("男频"))
                "female" in names -> DiscoverNativeCategory("0:$id", name, tr("女频"))
                else -> null
            }
        }.distinctBy { it.id }
        return DiscoverCatalog(feeds = listOf(DiscoverFeed("native", "番茄推荐"), DiscoverFeed("updates", "最近更新", "updates"),
            DiscoverFeed("top", "番茄作品榜", "ranking")), categories = categories, declared = true, explicit = true,
            dated = true, capabilities = mapOf("updates" to listOf("最新"), "ranking" to listOf("热门")))
            .also { savedCatalog = CatalogCache(System.currentTimeMillis(), rules, it) }
    }
    suspend fun discover(q: DiscoverQuery, rules: ManagedNativeNovel? = null): DiscoverPage {
        val catalog = catalog(rules)
        val kind = q.feedId ?: if (q.dimension == DiscoverDimension.UPDATES) "updates" else "top"
        if (q.feedId == null && !catalog.supports(q.dimension, q.range)) return DiscoverPage(supported = false, catalog = catalog)
        val selected = (listOfNotNull(q.categoryId) + q.categoryIds).distinct()
        require(selected.all { id -> catalog.categories.any { it.id == id } }) { tr("番茄分类已变化，请重新选择") }
        val labels = catalog.categories.filter { it.id in selected }.map { it.label }.toSet()
        val arrays: List<Pair<List<JSONObject>, String>>
        var more = false
        var notice: String? = null
        when (kind) {
            "native" -> {
                arrays = listOf("0", "1").map { gender ->
                    val data = json("/api/rank/recommend/list", mapOf("type" to gender, "offset" to ((q.page - 1) * 20).toString(), "limit" to "20"), rules = rules).getJSONObject("data")
                    val rows = objects(data.optJSONArray(rules?.get("discoverRecommendListKey") ?: "list"))
                    more = more || q.page * 20 < data.optInt("total", q.page * 20)
                    rows to "番茄推荐"
                }
            }
            "updates" -> {
                // 最近更新接口会间歇性返回 total>0 但 data:[]（查询成功却没有行）；遇到空页短暂重试，
                // 重试绕过 60 秒响应缓存并交替 type 参数，避免把偶发空页当成"没有更新"展示。
                var data = JSONObject()
                var rows = emptyList<JSONObject>()
                for (attempt in 0..5) {
                    val payload = json(
                        "/api/rank/recent/update/list",
                        mapOf(
                            "offset" to ((q.page - 1) * 24).toString(),
                            "limit" to "24",
                            "type" to (attempt % 2).toString(),
                        ),
                        fresh = attempt > 0, rules = rules,
                    )
                    data = payload.optJSONObject("data") ?: JSONObject()
                    rows = objects(data.optJSONArray(rules?.get("discoverUpdatesListKey") ?: "data"))
                    if (rows.isNotEmpty() || data.optInt("total", 0) <= q.offset) break
                    if (attempt < 5) delay(150L)
                }
                val unavailable = rows.isEmpty() && data.optInt("total", 0) > q.offset
                if (unavailable) {
                    // 6 次都拿到空页时不要继续翻页，提示稍后重试，避免无限加载空页。
                    more = false
                    notice = tr("番茄最近更新暂时没有返回内容，请稍后重试")
                } else {
                    more = q.page * 24 < data.optInt("total", if (rows.size == 24) q.page * 24 + 1 else 0)
                }
                arrays = listOf(rows to "番茄章节更新")
            }
            "top" -> {
                // This public top list supplies ordinary Unicode. The separate /rank/category/list
                // web-font payload is not ordinary text and must never be shown as unreadable PUA.
                val data = json("/api/author/misc/top_book_list/v1/", mapOf("offset" to "0", "limit" to "200"), rules = rules)
                val key = rules?.get("discoverRankingListKey") ?: "book_list"
                val all = objects(data.optJSONArray(key) ?: data.optJSONObject("data")?.optJSONArray(key))
                    .filter { labels.isEmpty() || it.optString("category") in labels }
                more = q.page * 24 < all.size
                arrays = listOf(all.drop((q.page - 1) * 24).take(24) to "番茄作品榜")
            }
            else -> return DiscoverPage(supported = false, notice = "番茄未提供此栏目", catalog = catalog)
        }
        val rows = arrays.flatMap { (items, origin) -> items.mapNotNull { o -> entry(o, origin, kind == "top", rules) } }
            .distinctBy { it.book.id }.filter { labels.isEmpty() || it.book.novelInfo?.category in labels }
            .mapIndexed { i, e -> e.copy(nativeOrder = q.offset + i, rank = if (kind == "top") q.offset + i + 1 else null) }
        return DiscoverPage(rows, hasMore = more, catalog = catalog, native = true, notice = notice)
    }
    private fun entry(o: JSONObject, origin: String, ranked: Boolean, rules: ManagedNativeNovel?): DiscoverEntry? {
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
            when (val value = o.opt(key)) {
                is String -> value.takeIf(String::isNotBlank)
                is Number -> value.toString()
                else -> null
            }
        }.orEmpty()
        val id = text("bookId", "book_id")
        val title = rules?.get("discoverTitleKey")?.let { text(it) } ?: text("bookName", "book_name")
        if (!id.matches(Regex("[0-9]{18,20}")) || title.isBlank()) return null
        require(title.none { it.code in 0xe000..0xf8ff }) { tr("番茄当前返回字形编码，未展示乱码作品") }
        val updated = text("updateTime", "lastChapterUpdateTime").toLongOrNull()?.takeIf { it > 0 }?.times(1000)
        val latest = text("title", "lastChapterTitle").takeIf(String::isNotBlank)
        val info = NovelInfo(category = text("category").takeIf(String::isNotBlank), synopsis = text("abstract").takeIf(String::isNotBlank),
            latestChapter = latest, status = when (text("creationStatus", "creation_status")) { "0" -> tr("已完结"); "1" -> tr("连载中"); else -> null })
        val book = SearchBook(id, "fanqie", title, text("author"), cover = text("thumbUri", "thumb_url")
            .takeIf { it.isNotBlank() && rules?.hasDiscoverRouteOverrides() != true },
            format = "epub", language = "中文", description = info.synopsis, novelInfo = info)
        return DiscoverEntry(book, updatedAt = updated, latestChapter = latest, native = true, origin = origin,
            statistic = if (ranked) text("rank_score").takeIf(String::isNotBlank) else null)
    }
    private fun objects(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull(a::optJSONObject)
}
