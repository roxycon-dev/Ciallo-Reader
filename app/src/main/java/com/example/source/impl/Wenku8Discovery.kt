package com.example.source.impl

import com.example.i18n.tr

import com.example.discover.*
import com.example.source.SearchBook
import com.example.source.sync.ManagedNativeNovel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File

/** The API ignores unknown sort parameters. Sort its complete, cached metadata instead. */
internal class Wenku8Discovery(
    private val home: HttpUrl,
    private val cacheFile: File,
    private val json: suspend (HttpUrl) -> JSONObject,
    private val book: (JSONObject) -> SearchBook,
    private val managedJson: (suspend (HttpUrl) -> JSONObject)? = null,
    private val fixedMetadataBook: ((JSONObject, ManagedNativeNovel) -> SearchBook)? = null,
) {
    private val mutex = Mutex()
    private data class Cached<T>(val at: Long, val rules: ManagedNativeNovel?, val value: T)
    private var memory: Cached<List<JSONObject>>? = null
    private var categories: Cached<DiscoverCatalog>? = null
    private val ttl = 60 * 60 * 1000L

    private suspend fun request(url: HttpUrl, rules: ManagedNativeNovel?): JSONObject {
        val path = rules?.discoverPath(url.encodedPath) ?: url.encodedPath
        return if (path == url.encodedPath) json(url) else requireNotNull(managedJson)
            .invoke(url.newBuilder().encodedPath(path).build())
    }

    suspend fun catalog(rules: ManagedNativeNovel? = null): DiscoverCatalog {
        categories?.takeIf { rules == it.rules && System.currentTimeMillis() - it.at < ttl }?.let { return it.value }
        val tags = request(home.resolve("/api/categories")!!, rules)
            .getJSONArray(rules?.get("discoverCategoryListKey") ?: "tags")
        return DiscoverCatalog(feeds = listOf(DiscoverFeed("native", "文库热度推荐"), DiscoverFeed("updates", "文库更新", "updates"),
            DiscoverFeed("heat", "文库热度分级榜", "ranking")),
            categories = (0 until tags.length()).flatMap { i -> splitTags(tags.getJSONObject(i).getString("name")) }
                .distinct().map { DiscoverNativeCategory(it, it, "文库标签") },
            declared = true, explicit = true, dated = true,
            capabilities = mapOf("updates" to listOf("最新"), "ranking" to listOf("热门", "飙升", "完结")))
            .also { categories = Cached(System.currentTimeMillis(), rules, it) }
    }
    private suspend fun index(rules: ManagedNativeNovel?): List<JSONObject> = mutex.withLock {
        val now = System.currentTimeMillis()
        memory?.takeIf { rules == it.rules && now - it.at < ttl }?.let { return@withLock it.value }
        val listKey = rules?.get("discoverListKey") ?: "items"
        // The old on-disk file holds raw same-site rows, not rendered titles. Only the original
        // list contract can share it; a changed list alias must prove its own response boundaries.
        val canUseOriginalDiskIndex = rules == null ||
            rules.keepsWenku8FixedMetadataRequest && listKey == "items"
        if (canUseOriginalDiskIndex && cacheFile.isFile && now - cacheFile.lastModified() in 0 until ttl) {
            val cached = runCatching { JSONObject(cacheFile.readText()).takeIf { it.optString("owner") == home.toString() }
                ?.getJSONArray("items")?.let(::objects) }.getOrNull()
            if (!cached.isNullOrEmpty()) { memory = Cached(cacheFile.lastModified(), rules, cached); return@withLock cached }
        }
        suspend fun list(page: Int) = request(home.resolve("/api/books")!!.newBuilder()
            .addQueryParameter("page", page.toString()).addQueryParameter("limit", "60").build(), rules)
        val first = list(1)
        val pages = first.getInt("pages")
        require(pages in 1..120) { tr("文库目录规模已变化，请更新书源适配") }
        val rows = objects(first.getJSONArray(listKey)) + coroutineScope {
            (2..pages).toList().chunked(4).flatMap { batch ->
                batch.map { page -> async { objects(list(page).getJSONArray(listKey)) } }.awaitAll().flatten()
            }
        }
        val distinct = rows.distinctBy { it.getLong("id") }
        require(distinct.size == first.getInt("total")) { tr("文库目录在加载时发生变化，请刷新后重试") }
        // Keep metadata only. No EPUBs, covers, chapter bodies or per-book detail calls.
        if (canUseOriginalDiskIndex) runCatching {
            cacheFile.parentFile?.mkdirs()
            val temp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
            temp.writeText(JSONObject().put("owner", home.toString()).put("items", JSONArray(distinct)).toString())
            if (!temp.renameTo(cacheFile)) { temp.copyTo(cacheFile, overwrite = true); temp.delete() }
        }
        memory = Cached(now, rules, distinct)
        distinct
    }
    suspend fun discover(q: DiscoverQuery, rules: ManagedNativeNovel? = null): DiscoverPage {
        val catalog = catalog(rules)
        val scoreKey = rules?.get("discoverScoreKey") ?: "heat"
        if (q.feedId == null && !catalog.supports(q.dimension, q.range)) return DiscoverPage(supported = false, catalog = catalog)
        val selected = (listOfNotNull(q.categoryId) + q.categoryIds).toSet()
        require(selected.all { id -> catalog.categories.any { it.id == id } }) { tr("文库标签已变化，请重新选择") }
        val updates = q.feedId == "updates" || (q.feedId == null && q.dimension == DiscoverDimension.UPDATES)
        val growth = q.feedId == null && q.range == "飙升"
        val filtered = index(rules).filter { o ->
            (selected.isEmpty() || tags(o).any { it in selected }) &&
                (q.range != "完结" || q.feedId != null || o.optString("status") == "completed")
        }
        val ordered = if (updates) filtered.sortedWith(compareByDescending<JSONObject> { DiscoverEngine.parseDate(it.optString("updatedAt")) ?: Long.MIN_VALUE }.thenByDescending { it.optLong("id") })
        else if (q.feedId == "native") filtered.sortedWith(compareByDescending<JSONObject> {
            grade(it.optString(scoreKey), false) * 2 + grade(it.optString(scoreKey), true)
        }.thenByDescending { it.optString("updatedAt") }.thenByDescending { it.optLong("id") })
        else filtered.sortedWith(compareByDescending<JSONObject> { grade(it.optString(scoreKey), growth) }
            .thenByDescending { grade(it.optString(scoreKey), !growth) }.thenByDescending { it.optLong("id") })
        val origin = if (updates) tr("文库更新日期") else if (q.feedId == "native") tr("文库热度与上升等级推荐") else if (growth) tr("文库热度上升等级") else tr("文库热度等级")
        val rows = ordered.drop((q.page - 1) * 24).take(24).mapIndexed { i, o ->
            val fixedBook = rules?.takeIf { it.keepsWenku8FixedMetadataRequest }
                ?.let { fixedMetadataBook?.invoke(o, it) }
            val b = (fixedBook ?: book(o)).let { b -> b.copy(
                title = if (fixedBook != null) b.title
                    else rules?.get("discoverTitleKey")?.let { o.optString(it).takeIf(String::isNotBlank) } ?: b.title,
                cover = if (rules?.hasDiscoverRouteOverrides() == true) null else b.cover,
                novelInfo = b.novelInfo?.copy(tags = tags(o))) }
            DiscoverEntry(b, updatedAt = DiscoverEngine.parseDate(o.optString("updatedAt")), nativeOrder = q.offset + i,
                native = true, origin = origin, statistic = o.optString(scoreKey).takeIf(String::isNotBlank))
        }
        return DiscoverPage(rows, hasMore = q.page * 24 < ordered.size, catalog = catalog, native = true,
            notice = if (updates) tr("按文库公开更新日期整理") else tr("按文库公开热度及上升等级整理；同等级不代表精确点击名次"))
    }
    private fun objects(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
    private fun tags(o: JSONObject) = o.optJSONArray("tags")?.let { a -> (0 until a.length()).flatMap { splitTags(a.optString(it)) } }.orEmpty()
    private fun splitTags(value: String) = Jsoup.parse(value).text().split(Regex("[\\s\\u00a0]+" )).filter(String::isNotBlank)
    internal fun grade(value: String, growth: Boolean): Int {
        val text = if (growth) value.substringAfter('：', "") else value.substringBefore('级')
        val level = Regex("S{1,3}|[A-E]", RegexOption.IGNORE_CASE).find(text)?.value?.uppercase() ?: return -1
        return listOf("E", "D", "C", "B", "A", "S", "SS", "SSS").indexOf(level)
    }
}
