package com.example.discover

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.source.ComicInfo
import com.example.source.NovelInfo
import com.example.source.SearchBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class DiscoverStore(context: Context, val partition: DiscoverPartition = DiscoverPartition.COMIC) {
    val prefs: SharedPreferences = context.getSharedPreferences("discover_preferences${partition.preferenceSuffix}", Context.MODE_PRIVATE)
    private val app = context.applicationContext
    private val cacheDir get() = java.io.File(app.cacheDir, "discover${partition.preferenceSuffix}")
    private val legacy by lazy { app.getSharedPreferences("discover_cache${partition.preferenceSuffix}", Context.MODE_PRIVATE) }

    private fun cacheFile(key: String) = java.io.File(cacheDir,
        com.example.download.downloadSha256(key.toByteArray()) + ".json")

    // All cache operations run on IO. Keep readers, eviction and cleanup across instances serialized.
    private companion object {
        val cacheLock = Any()
        val writes = Array(DiscoverPartition.entries.size) { Mutex() }
        val generations = java.util.concurrent.atomic.AtomicLongArray(DiscoverPartition.entries.size)
    }

    internal val generation: Long get() = generations.get(partition.ordinal)

    // Serialize submissions before dispatching to IO. An older, slower serializer
    // must not replace the last metadata-enriched version of the same page.
    internal suspend fun persistPage(
        key: String, entries: List<DiscoverEntry>, navigation: JSONObject, submitted: Long
    ) = writes[partition.ordinal].withLock {
        if (submitted != generation) return@withLock
        withContext(Dispatchers.IO) {
            writeSnapshot(key, entries, navigation, submitted) { ensureActive() }
        }
    }

    private fun readSnapshot(key: String): JSONObject {
        val raw = synchronized(cacheLock) {
            // AtomicFile may still have a recoverable .bak when the primary is absent.
            try {
                android.util.AtomicFile(cacheFile(key)).readFully().decodeToString()
            } catch (_: java.io.FileNotFoundException) {
                legacy.getString(key, null) ?: "{}"
            }
        }
        return JSONObject(raw)
    }

    fun clearCache() = synchronized(cacheLock) {
        generations.incrementAndGet(partition.ordinal)
        legacy.edit().clear().apply()
        cacheDir.listFiles()?.forEach { it.delete() }
    }
    fun string(key: String, default: String) = prefs.getString(key, default) ?: default
    fun layout(): DiscoverLayout {
        val saved = string("layout", DiscoverLayout.GRID.name)
        return DiscoverLayout.entries.firstOrNull { it.name == saved } ?: DiscoverLayout.GRID
    }
    fun flag(key: String, default: Boolean = true) = prefs.getBoolean(key, default)
    fun selection(key: String) = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
    fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    fun put(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    fun put(key: String, value: Set<String>) { prefs.edit().putStringSet(key, value).apply() }
    fun block(work: DiscoverWork) {
        val identities = setOf(work.key) + work.variants.map { DiscoverEngine.identity(it) }
        val groups = runCatching { JSONObject(string("blocked_groups", "{}")) }.getOrDefault(JSONObject())
        groups.put(work.key, JSONArray(identities.toList()))
        val labels = runCatching { JSONObject(string("blocked_labels", "{}")) }.getOrDefault(JSONObject())
        labels.put(work.key, work.book.title)
        prefs.edit().putStringSet("blocked", selection("blocked") + identities)
            .putString("blocked_groups", groups.toString()).putString("blocked_labels", labels.toString()).apply()
    }
    fun unblock(key: String) {
        val groups = runCatching { JSONObject(string("blocked_groups", "{}")) }.getOrDefault(JSONObject())
        val aliases = groups.optJSONArray(key)
        val removed = setOf(key) + (0 until (aliases?.length() ?: 0)).map { aliases!!.getString(it) }
        groups.remove(key)
        val labels = runCatching { JSONObject(string("blocked_labels", "{}")) }.getOrDefault(JSONObject())
        labels.remove(key)
        val retained = (groups.keys().asSequence().toList()).flatMap { group ->
            val list = groups.optJSONArray(group) ?: JSONArray()
            (0 until list.length()).map { list.getString(it) }
        }.toSet()
        prefs.edit().putStringSet("blocked", (selection("blocked") - removed) + retained)
            .putString("blocked_groups", groups.toString()).putString("blocked_labels", labels.toString()).apply()
    }
    fun blockedWorks(): List<Pair<String, String>> {
        val labels = runCatching { JSONObject(string("blocked_labels", "{}")) }.getOrDefault(JSONObject())
        val groups = runCatching { JSONObject(string("blocked_groups", "{}")) }.getOrDefault(JSONObject())
        val grouped = groups.keys().asSequence().toList().flatMap { key ->
            val aliases = groups.optJSONArray(key) ?: JSONArray()
            (0 until aliases.length()).map { aliases.getString(it) }
        }.toSet()
        return labels.keys().asSequence().map { it to labels.getString(it) }.toList() +
            (selection("blocked") - grouped).map { it to it.removePrefix("title:").substringBefore('|') }
    }
    fun clearBlocked() { prefs.edit().remove("blocked").remove("blocked_groups").remove("blocked_labels").apply() }
    internal data class CachedPage(val entries: List<DiscoverEntry>, val navigation: JSONObject?)

    fun readCache(key: String): List<DiscoverEntry> = readPage(key)?.entries.orEmpty()

    // Read the rows and their cursor from the same atomic version, and parse once.
    internal fun readPage(key: String): CachedPage? = runCatching {
        val json = readSnapshot(key)
        if (System.currentTimeMillis() - json.optLong("savedAt") > string("cache_hours", "24").toLong() * 3_600_000) return@runCatching null
        val rows = json.optJSONArray("entries") ?: JSONArray()
        val entries = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val tags = row.optJSONArray("tags") ?: JSONArray()
            val aliases = row.optJSONArray("aliases") ?: JSONArray()
            fun long(name: String): Long? = if (row.has(name) && !row.isNull(name)) row.getLong(name) else null
            DiscoverEntry(SearchBook(row.getString("id"), row.getString("source"), row.getString("title"), row.optString("author"),
                row.optString("cover").ifBlank { null }, format = row.optString("format", "漫画"), comicId = row.optString("comicId").ifBlank { null },
                description = row.optString("description").ifBlank { null },
                language = row.optString("language").ifBlank { null },
                downloadUrl = row.optString("downloadUrl").ifBlank { null },
                novelInfo = row.optJSONObject("novel")?.let { n -> NovelInfo(
                    synopsis = n.optString("synopsis").ifBlank { null }, status = n.optString("status").ifBlank { null },
                    category = n.optString("category").ifBlank { null }, latestChapter = n.optString("latestChapter").ifBlank { null },
                    updatedAt = n.optString("updatedAt").ifBlank { null }, translation = n.optString("translation").ifBlank { null },
                    notice = n.optString("notice").ifBlank { null },
                    tags = n.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()) },
                comicInfo = ComicInfo(tags = (0 until tags.length()).map { tags.getString(it) },
                    alternateTitles = (0 until aliases.length()).map { aliases.getString(it) }, status = row.optString("status").ifBlank { null })),
                updatedAt = long("updatedAt"), latestChapter = row.optString("latestChapter").ifBlank { null },
                discussions = long("discussions"), clicks = long("clicks"), rank = long("rank")?.toInt(),
                rankChange = long("rankChange")?.toInt(), growth = if (row.has("growth")) row.optDouble("growth") else null,
                newEntry = row.optBoolean("newEntry"), hotComment = row.optString("hotComment").ifBlank { null },
                canonicalId = row.optString("canonicalId").ifBlank { null }, nativeOrder = long("nativeOrder")?.toInt(),
                origin = row.optString("origin").ifBlank { null }, subtitle = row.optString("subtitle").ifBlank { null }, native = row.optBoolean("native"), statistic = row.optString("statistic").ifBlank { null })
        }
        CachedPage(entries, json.optJSONObject("navigation"))
    }.getOrNull()
    fun readNavigation(key: String): JSONObject? = runCatching {
        val json = readSnapshot(key)
        if (System.currentTimeMillis() - json.optLong("savedAt") > string("cache_hours", "24").toLong() * 3_600_000) null
        else json.optJSONObject("navigation")
    }.getOrNull()
    fun writeCache(key: String, entries: List<DiscoverEntry>, navigation: JSONObject? = null) =
        writeSnapshot(key, entries, navigation, generation) {}

    private inline fun writeSnapshot(
        key: String, entries: List<DiscoverEntry>, navigation: JSONObject?,
        submitted: Long, checkActive: () -> Unit
    ) {
        if (submitted != generation || !flag("cache")) return
        val rows = JSONArray()
        entries.take(300).forEach { e ->
            checkActive()
            rows.put(JSONObject().put("id", e.book.id).put("source", e.book.sourceId)
            .put("format", e.book.format).put("comicId", e.book.comicId.orEmpty())
            .put("description", e.book.description.orEmpty()).put("language", e.book.language.orEmpty()).put("downloadUrl", e.book.downloadUrl.orEmpty())
            .put("novel", e.book.novelInfo?.let { n -> JSONObject().put("synopsis", n.synopsis.orEmpty()).put("status", n.status.orEmpty())
                .put("category", n.category.orEmpty()).put("latestChapter", n.latestChapter.orEmpty()).put("updatedAt", n.updatedAt.orEmpty())
                .put("translation", n.translation.orEmpty()).put("notice", n.notice.orEmpty()).put("tags", JSONArray(n.tags)) })
            .put("title", e.book.title).put("author", e.book.author).put("cover", e.book.cover.orEmpty())
            .put("tags", JSONArray(e.book.comicInfo?.tags.orEmpty())).put("aliases", JSONArray(e.book.comicInfo?.alternateTitles.orEmpty())).put("status", e.book.comicInfo?.status.orEmpty())
            .put("updatedAt", e.updatedAt).put("latestChapter", e.latestChapter).put("discussions", e.discussions)
            .put("clicks", e.clicks).put("rank", e.rank).put("rankChange", e.rankChange).put("growth", e.growth)
            .put("newEntry", e.newEntry).put("hotComment", e.hotComment).put("canonicalId", e.canonicalId)
            .put("nativeOrder", e.nativeOrder).put("origin", e.origin).put("subtitle", e.subtitle).put("native", e.native).put("statistic", e.statistic)) }
        val json = JSONObject().put("savedAt", System.currentTimeMillis()).put("entries", rows)
            .put("navigation", navigation ?: readNavigation(key)).toString()
        synchronized(cacheLock) {
            checkActive()
            if (submitted != generation || !flag("cache")) return
            try {
                val target = cacheFile(key)
                val atomic = android.util.AtomicFile(target)
                val stream = atomic.startWrite()
                try {
                    stream.write(json.toByteArray())
                    checkActive()
                    atomic.finishWrite(stream)
                } catch (failure: Throwable) {
                    atomic.failWrite(stream)
                    throw failure
                }
                if (legacy.contains(key)) legacy.edit().remove(key).apply()
                cacheDir.listFiles().orEmpty().filter { it.extension == "json" && it != target }
                    .sortedByDescending { it.lastModified() }.drop(23).forEach { it.delete() }
            } catch (_: java.io.IOException) {
                // Running out of cache space must not fail a successful source request.
            }
        }
    }
}

@Composable
fun rememberDiscoverStore(partition: DiscoverPartition = DiscoverPartition.COMIC): Pair<DiscoverStore, Int> {
    val context = LocalContext.current
    val store = remember(context, partition) { DiscoverStore(context.applicationContext, partition) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        store.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return store to revision
}
