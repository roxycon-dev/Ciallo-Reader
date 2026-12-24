package com.example.sync.webdav

import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.Bookmark
import com.example.data.Highlight
import com.example.data.favorite.FAV_DEFAULT_CATEGORY
import com.example.data.favorite.FavoriteCategoryEntity
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.favoriteKey
import com.example.god.GodMomentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Per-device CRDT state sync for Favorites & Categories and Annotations & God Moments
 * (ported from Kazumi's `danmaku_shield_sync.dart` + `collect_sync_merger.dart` architecture).
 *
 * Every entry carries `(updatedAt, deviceId, deleted)` tombstones so offline edits and removals
 * converge deterministically across devices without resurrecting deleted entries.
 */
data class FavoriteSyncEntry(
    val sourceId: String,
    val comicId: String,
    val title: String,
    val author: String = "",
    val coverUrl: String? = null,
    val serialStatus: String = "unknown",
    val categoryNames: List<String> = emptyList(),
    val favoritedAt: Long = 0L,
    val sortOrder: Int = 0,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
) {
    val key: String get() = favoriteKey(sourceId, comicId)

    fun compareVersionTo(other: FavoriteSyncEntry): Int {
        val t = updatedAt.compareTo(other.updatedAt)
        if (t != 0) return t
        val d = deviceId.compareTo(other.deviceId)
        if (d != 0) return d
        return (if (deleted) 1 else 0).compareTo(if (other.deleted) 1 else 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        put("comicId", comicId)
        put("title", title)
        put("author", author)
        put("coverUrl", coverUrl ?: JSONObject.NULL)
        put("serialStatus", serialStatus)
        put("categoryNames", JSONArray(categoryNames))
        put("favoritedAt", favoritedAt)
        put("sortOrder", sortOrder)
        put("updatedAt", updatedAt)
        put("deviceId", deviceId)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(json: JSONObject): FavoriteSyncEntry {
            val sourceId = json.getString("sourceId")
            val comicId = json.getString("comicId")
            val updatedAt = json.getLong("updatedAt")
            val deviceId = json.getString("deviceId")
            require(sourceId.isNotBlank() && comicId.isNotBlank() && updatedAt >= 0L && deviceId.isNotBlank()) {
                "Invalid favorite sync entry"
            }
            val cats = mutableListOf<String>()
            json.optJSONArray("categoryNames")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val name = arr.optString(i).trim()
                    if (name.isNotEmpty()) cats.add(name)
                }
            }
            return FavoriteSyncEntry(
                sourceId = sourceId,
                comicId = comicId,
                title = json.optString("title", ""),
                author = json.optString("author", ""),
                coverUrl = if (json.isNull("coverUrl") || !json.has("coverUrl")) null else json.optString("coverUrl").ifBlank { null },
                serialStatus = json.optString("serialStatus", "unknown"),
                categoryNames = cats,
                favoritedAt = json.optLong("favoritedAt", updatedAt),
                sortOrder = json.optInt("sortOrder", 0),
                updatedAt = updatedAt,
                deviceId = deviceId,
                deleted = json.getBoolean("deleted"),
            )
        }
    }
}

data class FavoriteCategorySyncEntry(
    val name: String,
    val sortOrder: Int = 0,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
) {
    fun compareVersionTo(other: FavoriteCategorySyncEntry): Int {
        val t = updatedAt.compareTo(other.updatedAt)
        if (t != 0) return t
        val d = deviceId.compareTo(other.deviceId)
        if (d != 0) return d
        return (if (deleted) 1 else 0).compareTo(if (other.deleted) 1 else 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("sortOrder", sortOrder)
        put("updatedAt", updatedAt)
        put("deviceId", deviceId)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(json: JSONObject): FavoriteCategorySyncEntry {
            val name = json.getString("name")
            val updatedAt = json.getLong("updatedAt")
            val deviceId = json.getString("deviceId")
            require(name.isNotBlank() && updatedAt >= 0L && deviceId.isNotBlank()) {
                "Invalid favorite category sync entry"
            }
            return FavoriteCategorySyncEntry(
                name = name,
                sortOrder = json.optInt("sortOrder", 0),
                updatedAt = updatedAt,
                deviceId = deviceId,
                deleted = json.getBoolean("deleted"),
            )
        }
    }
}

data class FavoritesSyncState(
    val entries: Map<String, FavoriteSyncEntry> = emptyMap(),
    val categories: Map<String, FavoriteCategorySyncEntry> = emptyMap(),
) {
    fun merge(other: FavoritesSyncState): FavoritesSyncState {
        val mergedEntries = entries.toMutableMap()
        for ((k, candidate) in other.entries) {
            val prev = mergedEntries[k]
            if (prev == null || candidate.compareVersionTo(prev) > 0) {
                mergedEntries[k] = candidate
            }
        }
        val mergedCats = categories.toMutableMap()
        for ((k, candidate) in other.categories) {
            val prev = mergedCats[k]
            if (prev == null || candidate.compareVersionTo(prev) > 0) {
                mergedCats[k] = candidate
            }
        }
        return FavoritesSyncState(mergedEntries, mergedCats)
    }

    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("entries", JSONArray().apply {
            entries.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("categories", JSONArray().apply {
            categories.values.sortedBy { it.name }.forEach { put(it.toJson()) }
        })
    }.toString()

    companion object {
        fun decode(raw: String): FavoritesSyncState {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1) { "Unsupported favorites sync version" }
            val entriesArr = json.getJSONArray("entries")
            val entries = linkedMapOf<String, FavoriteSyncEntry>()
            for (i in 0 until entriesArr.length()) {
                val entry = FavoriteSyncEntry.fromJson(entriesArr.getJSONObject(i))
                val prev = entries[entry.key]
                if (prev == null || entry.compareVersionTo(prev) > 0) {
                    entries[entry.key] = entry
                }
            }
            val cats = linkedMapOf<String, FavoriteCategorySyncEntry>()
            json.optJSONArray("categories")?.let { catsArr ->
                for (i in 0 until catsArr.length()) {
                    val cat = FavoriteCategorySyncEntry.fromJson(catsArr.getJSONObject(i))
                    val prev = cats[cat.name]
                    if (prev == null || cat.compareVersionTo(prev) > 0) {
                        cats[cat.name] = cat
                    }
                }
            }
            return FavoritesSyncState(entries, cats)
        }
    }
}

/* ──────────────── Annotations & God Moments CRDT Sync ──────────────── */

data class GodMomentSyncEntry(
    val contentType: String,
    val bookId: String,
    val chapterId: String,
    val bookTitle: String,
    val chapterTitle: String,
    val chapterNumber: Int,
    val title: String,
    val titleIsCustom: Boolean,
    val rating: Float,
    val note: String,
    val coverSource: String,
    val cropParams: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
) {
    val key: String get() = "$bookId::$chapterId"

    fun compareVersionTo(other: GodMomentSyncEntry): Int {
        val t = updatedAt.compareTo(other.updatedAt)
        if (t != 0) return t
        val d = deviceId.compareTo(other.deviceId)
        if (d != 0) return d
        return (if (deleted) 1 else 0).compareTo(if (other.deleted) 1 else 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("contentType", contentType)
        put("bookId", bookId)
        put("chapterId", chapterId)
        put("bookTitle", bookTitle)
        put("chapterTitle", chapterTitle)
        put("chapterNumber", chapterNumber)
        put("title", title)
        put("titleIsCustom", titleIsCustom)
        put("rating", rating.toDouble())
        put("note", note)
        put("coverSource", coverSource)
        put("cropParams", cropParams)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("deviceId", deviceId)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(json: JSONObject): GodMomentSyncEntry {
            val bookId = json.getString("bookId")
            val chapterId = json.getString("chapterId")
            val updatedAt = json.getLong("updatedAt")
            val deviceId = json.getString("deviceId")
            require(bookId.isNotBlank() && chapterId.isNotBlank() && updatedAt >= 0L && deviceId.isNotBlank()) {
                "Invalid god moment sync entry"
            }
            return GodMomentSyncEntry(
                contentType = json.optString("contentType", "comic"),
                bookId = bookId,
                chapterId = chapterId,
                bookTitle = json.optString("bookTitle", ""),
                chapterTitle = json.optString("chapterTitle", ""),
                chapterNumber = json.optInt("chapterNumber", 0),
                title = json.optString("title", ""),
                titleIsCustom = json.optBoolean("titleIsCustom", false),
                rating = json.optDouble("rating", 5.0).toFloat().coerceIn(0.5f, 5.0f),
                note = json.optString("note", ""),
                coverSource = json.optString("coverSource", "page|0|"),
                cropParams = json.optString("cropParams", "1.0,0.0,0.0,0.0,0.0,0.0,1.0,1.0"),
                createdAt = json.optLong("createdAt", updatedAt),
                updatedAt = updatedAt,
                deviceId = deviceId,
                deleted = json.getBoolean("deleted"),
            )
        }
    }
}

data class BookmarkSyncEntry(
    val bookStableKey: String,
    val chapterIndex: Int,
    val scrollOffset: Int,
    val rawOffset: Int?,
    val title: String,
    val snippet: String,
    val createdTime: Long,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
) {
    val key: String get() = "$bookStableKey::$chapterIndex::${rawOffset ?: scrollOffset}"

    fun compareVersionTo(other: BookmarkSyncEntry): Int {
        val t = updatedAt.compareTo(other.updatedAt)
        if (t != 0) return t
        val d = deviceId.compareTo(other.deviceId)
        if (d != 0) return d
        return (if (deleted) 1 else 0).compareTo(if (other.deleted) 1 else 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("bookStableKey", bookStableKey)
        put("chapterIndex", chapterIndex)
        put("scrollOffset", scrollOffset)
        put("rawOffset", rawOffset ?: JSONObject.NULL)
        put("title", title)
        put("snippet", snippet)
        put("createdTime", createdTime)
        put("updatedAt", updatedAt)
        put("deviceId", deviceId)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(json: JSONObject): BookmarkSyncEntry {
            val bookStableKey = json.getString("bookStableKey")
            val updatedAt = json.getLong("updatedAt")
            val deviceId = json.getString("deviceId")
            require(bookStableKey.isNotBlank() && updatedAt >= 0L && deviceId.isNotBlank()) {
                "Invalid bookmark sync entry"
            }
            return BookmarkSyncEntry(
                bookStableKey = bookStableKey,
                chapterIndex = json.getInt("chapterIndex"),
                scrollOffset = json.optInt("scrollOffset", 0),
                rawOffset = if (json.isNull("rawOffset") || !json.has("rawOffset")) null else json.optInt("rawOffset"),
                title = json.optString("title", ""),
                snippet = json.optString("snippet", ""),
                createdTime = json.optLong("createdTime", updatedAt),
                updatedAt = updatedAt,
                deviceId = deviceId,
                deleted = json.getBoolean("deleted"),
            )
        }
    }
}

data class HighlightSyncEntry(
    val bookStableKey: String,
    val chapterIndex: Int,
    val selectedText: String,
    val note: String,
    val colorHex: String,
    val startOffset: Int?,
    val endOffset: Int?,
    val markStyle: String?,
    val createdTime: Long,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
) {
    val key: String get() = "$bookStableKey::$chapterIndex::${startOffset ?: -1}::${endOffset ?: -1}::${selectedText.hashCode()}"

    fun compareVersionTo(other: HighlightSyncEntry): Int {
        val t = updatedAt.compareTo(other.updatedAt)
        if (t != 0) return t
        val d = deviceId.compareTo(other.deviceId)
        if (d != 0) return d
        return (if (deleted) 1 else 0).compareTo(if (other.deleted) 1 else 0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("bookStableKey", bookStableKey)
        put("chapterIndex", chapterIndex)
        put("selectedText", selectedText)
        put("note", note)
        put("colorHex", colorHex)
        put("startOffset", startOffset ?: JSONObject.NULL)
        put("endOffset", endOffset ?: JSONObject.NULL)
        put("markStyle", markStyle ?: JSONObject.NULL)
        put("createdTime", createdTime)
        put("updatedAt", updatedAt)
        put("deviceId", deviceId)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(json: JSONObject): HighlightSyncEntry {
            val bookStableKey = json.getString("bookStableKey")
            val updatedAt = json.getLong("updatedAt")
            val deviceId = json.getString("deviceId")
            require(bookStableKey.isNotBlank() && updatedAt >= 0L && deviceId.isNotBlank()) {
                "Invalid highlight sync entry"
            }
            return HighlightSyncEntry(
                bookStableKey = bookStableKey,
                chapterIndex = json.getInt("chapterIndex"),
                selectedText = json.optString("selectedText", ""),
                note = json.optString("note", ""),
                colorHex = json.optString("colorHex", "#7FD8C8"),
                startOffset = if (json.isNull("startOffset") || !json.has("startOffset")) null else json.optInt("startOffset"),
                endOffset = if (json.isNull("endOffset") || !json.has("endOffset")) null else json.optInt("endOffset"),
                markStyle = if (json.isNull("markStyle") || !json.has("markStyle")) null else json.optString("markStyle"),
                createdTime = json.optLong("createdTime", updatedAt),
                updatedAt = updatedAt,
                deviceId = deviceId,
                deleted = json.getBoolean("deleted"),
            )
        }
    }
}

data class AnnotationsSyncState(
    val godMoments: Map<String, GodMomentSyncEntry> = emptyMap(),
    val bookmarks: Map<String, BookmarkSyncEntry> = emptyMap(),
    val highlights: Map<String, HighlightSyncEntry> = emptyMap(),
) {
    fun merge(other: AnnotationsSyncState): AnnotationsSyncState {
        val mergedGods = godMoments.toMutableMap()
        for ((k, candidate) in other.godMoments) {
            val prev = mergedGods[k]
            if (prev == null || candidate.compareVersionTo(prev) > 0) mergedGods[k] = candidate
        }
        val mergedBookmarks = bookmarks.toMutableMap()
        for ((k, candidate) in other.bookmarks) {
            val prev = mergedBookmarks[k]
            if (prev == null || candidate.compareVersionTo(prev) > 0) mergedBookmarks[k] = candidate
        }
        val mergedHighlights = highlights.toMutableMap()
        for ((k, candidate) in other.highlights) {
            val prev = mergedHighlights[k]
            if (prev == null || candidate.compareVersionTo(prev) > 0) mergedHighlights[k] = candidate
        }
        return AnnotationsSyncState(mergedGods, mergedBookmarks, mergedHighlights)
    }

    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("godMoments", JSONArray().apply {
            godMoments.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("bookmarks", JSONArray().apply {
            bookmarks.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
        put("highlights", JSONArray().apply {
            highlights.values.sortedBy { it.key }.forEach { put(it.toJson()) }
        })
    }.toString()

    companion object {
        fun decode(raw: String): AnnotationsSyncState {
            val json = JSONObject(raw)
            require(json.getInt("version") == 1) { "Unsupported annotations sync version" }
            val gods = linkedMapOf<String, GodMomentSyncEntry>()
            json.optJSONArray("godMoments")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = GodMomentSyncEntry.fromJson(arr.getJSONObject(i))
                    val prev = gods[item.key]
                    if (prev == null || item.compareVersionTo(prev) > 0) gods[item.key] = item
                }
            }
            val bookmarks = linkedMapOf<String, BookmarkSyncEntry>()
            json.optJSONArray("bookmarks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = BookmarkSyncEntry.fromJson(arr.getJSONObject(i))
                    val prev = bookmarks[item.key]
                    if (prev == null || item.compareVersionTo(prev) > 0) bookmarks[item.key] = item
                }
            }
            val highlights = linkedMapOf<String, HighlightSyncEntry>()
            json.optJSONArray("highlights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = HighlightSyncEntry.fromJson(arr.getJSONObject(i))
                    val prev = highlights[item.key]
                    if (prev == null || item.compareVersionTo(prev) > 0) highlights[item.key] = item
                }
            }
            return AnnotationsSyncState(gods, bookmarks, highlights)
        }
    }
}

/**
 * Persists local tombstone states and applies CRDT merges to Room for Favorites and Annotations.
 */
class WebDavCollectionSyncStore(
    private val baseDir: File,
    private val database: AppDatabase,
    private val deviceIdProvider: () -> String,
) {
    private val stateDir: File get() = File(baseDir, "webdav_collection_sync")
    private val favoritesStateFile: File get() = File(stateDir, "favorites_state.json")
    private val annotationsStateFile: File get() = File(stateDir, "annotations_state.json")

    private fun readSavedFavoritesState(): FavoritesSyncState =
        runCatching {
            if (favoritesStateFile.isFile) FavoritesSyncState.decode(favoritesStateFile.readText(Charsets.UTF_8))
            else FavoritesSyncState()
        }.getOrDefault(FavoritesSyncState())

    private fun writeSavedFavoritesState(state: FavoritesSyncState) {
        stateDir.mkdirs()
        favoritesStateFile.writeText(state.encode(), Charsets.UTF_8)
    }

    private fun readSavedAnnotationsState(): AnnotationsSyncState =
        runCatching {
            if (annotationsStateFile.isFile) AnnotationsSyncState.decode(annotationsStateFile.readText(Charsets.UTF_8))
            else AnnotationsSyncState()
        }.getOrDefault(AnnotationsSyncState())

    private fun writeSavedAnnotationsState(state: AnnotationsSyncState) {
        stateDir.mkdirs()
        annotationsStateFile.writeText(state.encode(), Charsets.UTF_8)
    }

    suspend fun mergeAndApplyFavorites(remoteState: FavoritesSyncState): FavoritesSyncState =
        withContext(Dispatchers.IO) {
            val deviceId = deviceIdProvider()
            val now = System.currentTimeMillis()
            val saved = readSavedFavoritesState()
            val favDao = database.favoriteDao()

            val liveFavorites = favDao.allFavoritesSync()
            val liveCategories = favDao.favoriteCategoriesSync()

            val localEntries = saved.entries.toMutableMap()
            val liveKeys = hashSetOf<String>()
            for (fav in liveFavorites) {
                val key = favoriteKey(fav.sourceId, fav.comicId)
                liveKeys.add(key)
                val catNames = fav.memberNames.filter { it != FAV_DEFAULT_CATEGORY }.sorted()
                val prev = localEntries[key]
                val changed = prev == null || prev.deleted ||
                    prev.title != fav.title ||
                    prev.author != fav.author ||
                    prev.coverUrl != fav.coverUrl ||
                    prev.categoryNames != catNames
                if (changed) {
                    val ts = maxOf(now, (prev?.updatedAt ?: 0L) + 1L)
                    localEntries[key] = FavoriteSyncEntry(
                        sourceId = fav.sourceId,
                        comicId = fav.comicId,
                        title = fav.title,
                        author = fav.author,
                        coverUrl = fav.coverUrl,
                        serialStatus = fav.serialStatus,
                        categoryNames = catNames,
                        favoritedAt = fav.favoritedAt,
                        sortOrder = fav.sortOrder,
                        updatedAt = ts,
                        deviceId = deviceId,
                        deleted = false,
                    )
                }
            }
            // Any entry previously synced as active that is no longer in Room becomes a deletion tombstone.
            for ((key, prev) in saved.entries) {
                if (!prev.deleted && key !in liveKeys) {
                    localEntries[key] = prev.copy(
                        updatedAt = maxOf(now, prev.updatedAt + 1L),
                        deviceId = deviceId,
                        deleted = true,
                    )
                }
            }

            val localCats = saved.categories.toMutableMap()
            val liveCatNames = hashSetOf<String>()
            for (cat in liveCategories) {
                if (cat.name == FAV_DEFAULT_CATEGORY) continue
                liveCatNames.add(cat.name)
                val prev = localCats[cat.name]
                if (prev == null || prev.deleted || prev.sortOrder != cat.sortOrder) {
                    localCats[cat.name] = FavoriteCategorySyncEntry(
                        name = cat.name,
                        sortOrder = cat.sortOrder,
                        updatedAt = maxOf(now, (prev?.updatedAt ?: 0L) + 1L),
                        deviceId = deviceId,
                        deleted = false,
                    )
                }
            }
            for ((name, prev) in saved.categories) {
                if (!prev.deleted && name !in liveCatNames) {
                    localCats[name] = prev.copy(
                        updatedAt = maxOf(now, prev.updatedAt + 1L),
                        deviceId = deviceId,
                        deleted = true,
                    )
                }
            }

            val merged = FavoritesSyncState(localEntries, localCats).merge(remoteState)

            database.withTransaction {
                // Ensure active categories exist and remove deleted ones.
                val existingCats = favDao.favoriteCategoriesSync().associateBy { it.name }.toMutableMap()
                for (cat in merged.categories.values) {
                    if (cat.name == FAV_DEFAULT_CATEGORY) continue
                    if (cat.deleted) {
                        if (cat.name in existingCats) {
                            favDao.deleteFavoriteCategoryAndRetag(cat.name, FAV_DEFAULT_CATEGORY)
                            existingCats.remove(cat.name)
                        }
                    } else if (cat.name !in existingCats) {
                        favDao.insertFavoriteCategory(
                            FavoriteCategoryEntity(name = cat.name, sortOrder = cat.sortOrder),
                        )
                    }
                }
                // Ensure any category referenced by active favorites also exists.
                val allReferencedCats = merged.entries.values
                    .filterNot { it.deleted }
                    .flatMap { it.categoryNames }
                    .filter { it.isNotBlank() && it != FAV_DEFAULT_CATEGORY }
                    .toSet()
                var nextOrder = favDao.favoriteCategoriesSync().size
                for (catName in allReferencedCats) {
                    if (favDao.favoriteCategoriesSync().none { it.name == catName }) {
                        favDao.insertFavoriteCategory(FavoriteCategoryEntity(name = catName, sortOrder = nextOrder++))
                    }
                }
                val catByName = favDao.favoriteCategoriesSync().associateBy { it.name }

                for (entry in merged.entries.values) {
                    val existing = favDao.favorite(entry.sourceId, entry.comicId)
                    if (entry.deleted) {
                        if (existing != null) {
                            favDao.deleteFavorite(entry.sourceId, entry.comicId)
                        }
                    } else {
                        val groups = entry.categoryNames
                            .mapNotNull { catByName[it] }
                            .filter { it.name != FAV_DEFAULT_CATEGORY && it.id > 0 }
                            .toSet()
                        val primaryCategory = groups.minByOrNull { it.id }?.name ?: FAV_DEFAULT_CATEGORY
                        val entity = (existing ?: FavoriteEntity(
                            sourceId = entry.sourceId,
                            comicId = entry.comicId,
                            title = entry.title,
                            author = entry.author,
                            coverUrl = entry.coverUrl,
                            serialStatus = entry.serialStatus,
                            categoryName = primaryCategory,
                            favoritedAt = entry.favoritedAt.takeIf { it > 0L } ?: now,
                            sortOrder = entry.sortOrder,
                        )).copy(
                            title = entry.title.ifBlank { existing?.title.orEmpty() },
                            author = entry.author.ifBlank { existing?.author.orEmpty() },
                            coverUrl = entry.coverUrl ?: existing?.coverUrl,
                            serialStatus = entry.serialStatus,
                            categoryName = primaryCategory,
                            sortOrder = entry.sortOrder,
                        )
                        if (existing == null) {
                            favDao.insertFavorite(entity.copy(categoryMemberships = groups))
                        } else {
                            favDao.updateFavorite(entity)
                            favDao.setFavoriteGroups(entry.sourceId, entry.comicId, groups)
                        }
                    }
                }
            }
            writeSavedFavoritesState(merged)
            merged
        }

    suspend fun mergeAndApplyAnnotations(remoteState: AnnotationsSyncState): AnnotationsSyncState =
        withContext(Dispatchers.IO) {
            val deviceId = deviceIdProvider()
            val now = System.currentTimeMillis()
            val saved = readSavedAnnotationsState()
            val godDao = database.godMomentDao()
            val bookDao = database.bookDao()

            // 1. Collect local God Moments + tombstones
            val liveGods = godDao.allSync()
            val localGods = saved.godMoments.toMutableMap()
            val liveGodKeys = hashSetOf<String>()
            for (g in liveGods) {
                val key = "${g.bookId}::${g.chapterId}"
                liveGodKeys.add(key)
                val prev = localGods[key]
                val changed = prev == null || prev.deleted ||
                    prev.title != g.title ||
                    prev.rating != g.rating ||
                    prev.note != g.note ||
                    prev.updatedAt < g.updatedAt
                if (changed) {
                    localGods[key] = GodMomentSyncEntry(
                        contentType = g.contentType,
                        bookId = g.bookId,
                        chapterId = g.chapterId,
                        bookTitle = g.bookTitle,
                        chapterTitle = g.chapterTitle,
                        chapterNumber = g.chapterNumber,
                        title = g.title,
                        titleIsCustom = g.titleIsCustom,
                        rating = g.rating,
                        note = g.note,
                        coverSource = g.coverSource,
                        cropParams = g.cropParams,
                        createdAt = g.createdAt,
                        updatedAt = maxOf(g.updatedAt, (prev?.updatedAt ?: 0L) + 1L),
                        deviceId = deviceId,
                        deleted = false,
                    )
                }
            }
            for ((key, prev) in saved.godMoments) {
                if (!prev.deleted && key !in liveGodKeys) {
                    localGods[key] = prev.copy(
                        updatedAt = maxOf(now, prev.updatedAt + 1L),
                        deviceId = deviceId,
                        deleted = true,
                    )
                }
            }

            // 2. Collect local Bookmarks & Highlights + tombstones
            val books = bookDao.getAllBooksSync()
            val booksByStableKey = books.associateBy { SyncedLocalBookProgress.stableKeyFor(it) }
            val localBookmarks = saved.bookmarks.toMutableMap()
            val localHighlights = saved.highlights.toMutableMap()
            val liveBookmarkKeys = hashSetOf<String>()
            val liveHighlightKeys = hashSetOf<String>()

            for (book in books) {
                val stableKey = SyncedLocalBookProgress.stableKeyFor(book)
                val bms = bookDao.getBookmarksForBook(book.id).first()
                for (bm in bms) {
                    val candidate = BookmarkSyncEntry(
                        bookStableKey = stableKey,
                        chapterIndex = bm.chapterIndex,
                        scrollOffset = bm.scrollOffset,
                        rawOffset = bm.rawOffset,
                        title = bm.title,
                        snippet = bm.snippet,
                        createdTime = bm.createdTime,
                        updatedAt = bm.createdTime,
                        deviceId = deviceId,
                        deleted = false,
                    )
                    liveBookmarkKeys.add(candidate.key)
                    val prev = localBookmarks[candidate.key]
                    if (prev == null || prev.deleted || prev.title != candidate.title || prev.snippet != candidate.snippet) {
                        localBookmarks[candidate.key] = candidate.copy(
                            updatedAt = maxOf(now, (prev?.updatedAt ?: 0L) + 1L),
                        )
                    }
                }
                val hls = bookDao.getHighlightsForBook(book.id).first()
                for (hl in hls) {
                    val candidate = HighlightSyncEntry(
                        bookStableKey = stableKey,
                        chapterIndex = hl.chapterIndex,
                        selectedText = hl.selectedText,
                        note = hl.note,
                        colorHex = hl.colorHex,
                        startOffset = hl.startOffset,
                        endOffset = hl.endOffset,
                        markStyle = hl.markStyle,
                        createdTime = hl.createdTime,
                        updatedAt = hl.createdTime,
                        deviceId = deviceId,
                        deleted = false,
                    )
                    liveHighlightKeys.add(candidate.key)
                    val prev = localHighlights[candidate.key]
                    if (prev == null || prev.deleted || prev.note != candidate.note || prev.colorHex != candidate.colorHex) {
                        localHighlights[candidate.key] = candidate.copy(
                            updatedAt = maxOf(now, (prev?.updatedAt ?: 0L) + 1L),
                        )
                    }
                }
            }
            for ((key, prev) in saved.bookmarks) {
                if (!prev.deleted && prev.bookStableKey in booksByStableKey && key !in liveBookmarkKeys) {
                    localBookmarks[key] = prev.copy(
                        updatedAt = maxOf(now, prev.updatedAt + 1L),
                        deviceId = deviceId,
                        deleted = true,
                    )
                }
            }
            for ((key, prev) in saved.highlights) {
                if (!prev.deleted && prev.bookStableKey in booksByStableKey && key !in liveHighlightKeys) {
                    localHighlights[key] = prev.copy(
                        updatedAt = maxOf(now, prev.updatedAt + 1L),
                        deviceId = deviceId,
                        deleted = true,
                    )
                }
            }

            val merged = AnnotationsSyncState(localGods, localBookmarks, localHighlights).merge(remoteState)

            database.withTransaction {
                for (entry in merged.godMoments.values) {
                    val existing = godDao.chapterSync(entry.bookId, entry.chapterId)
                    if (entry.deleted) {
                        if (existing != null) godDao.deleteForChapter(entry.bookId, entry.chapterId)
                    } else if (existing == null || entry.updatedAt > existing.updatedAt) {
                        godDao.upsert(
                            GodMomentEntity(
                                id = existing?.id ?: 0L,
                                contentType = entry.contentType,
                                bookId = entry.bookId,
                                chapterId = entry.chapterId,
                                bookTitle = entry.bookTitle,
                                chapterTitle = entry.chapterTitle,
                                chapterNumber = entry.chapterNumber,
                                title = entry.title,
                                titleIsCustom = entry.titleIsCustom,
                                rating = entry.rating,
                                note = entry.note,
                                coverPath = existing?.coverPath,
                                coverSource = entry.coverSource,
                                cropParams = entry.cropParams,
                                createdAt = entry.createdAt,
                                updatedAt = entry.updatedAt,
                            ),
                        )
                    }
                }

                for (entry in merged.bookmarks.values) {
                    val book = booksByStableKey[entry.bookStableKey] ?: continue
                    val existing = bookDao.getBookmarksForBook(book.id).first().firstOrNull {
                        it.chapterIndex == entry.chapterIndex && (it.rawOffset ?: it.scrollOffset) == (entry.rawOffset ?: entry.scrollOffset)
                    }
                    if (entry.deleted) {
                        if (existing != null) bookDao.deleteBookmark(existing.id)
                    } else if (existing == null) {
                        bookDao.insertBookmark(
                            Bookmark(
                                bookId = book.id,
                                chapterIndex = entry.chapterIndex,
                                scrollOffset = entry.scrollOffset,
                                title = entry.title,
                                snippet = entry.snippet,
                                createdTime = entry.createdTime,
                                rawOffset = entry.rawOffset,
                            ),
                        )
                    }
                }

                for (entry in merged.highlights.values) {
                    val book = booksByStableKey[entry.bookStableKey] ?: continue
                    val existing = bookDao.getHighlightsForBook(book.id).first().firstOrNull {
                        it.chapterIndex == entry.chapterIndex &&
                            it.startOffset == entry.startOffset &&
                            it.endOffset == entry.endOffset &&
                            it.selectedText == entry.selectedText
                    }
                    if (entry.deleted) {
                        if (existing != null) bookDao.deleteHighlight(existing.id)
                    } else if (existing == null || existing.note != entry.note || existing.colorHex != entry.colorHex) {
                        bookDao.insertHighlight(
                            Highlight(
                                id = existing?.id ?: 0,
                                bookId = book.id,
                                chapterIndex = entry.chapterIndex,
                                selectedText = entry.selectedText,
                                note = entry.note,
                                colorHex = entry.colorHex,
                                createdTime = entry.createdTime,
                                startOffset = entry.startOffset,
                                endOffset = entry.endOffset,
                                markStyle = entry.markStyle,
                            ),
                        )
                    }
                }
            }
            writeSavedAnnotationsState(merged)
            merged
        }
}
