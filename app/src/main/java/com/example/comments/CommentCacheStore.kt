package com.example.comments

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One bounded snapshot, loaded lazily. A cache write failure still permits in-memory reads. */
class CommentCacheStore(
    file: File,
    private val maxEntries: Int = 160,
    private val summaryTtlMs: Long = 30 * 60_000L,
    private val pageTtlMs: Long = 15 * 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class Entry(val savedAt: Long, val ttl: Long, val value: JSONObject, val bytes: Int)
    private val atomic = AtomicFile(file)
    private val lock = Any()
    private val entries by lazy { read() }
    private val revisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    internal val providerRevisions = revisions.asStateFlow()
    internal fun revision(providerId: String): Long = revisions.value[providerId] ?: 0L

    init { require(maxEntries > 0 && summaryTtlMs > 0 && pageTtlMs > 0) }

    suspend fun getSummary(key: String): ChapterCommentSummary? = disk {
        get("summary:$key")?.let { json ->
            CommentJson.summary(json, json.getString("providerId"), json.getString("providerName"),
                json.getString("remoteBookId"), json.getString("remoteChapterId"))
        }
    }

    suspend fun putSummary(key: String, summary: ChapterCommentSummary, revision: Long = revision(summary.providerId)) = disk {
        if (revision != revision(summary.providerId)) return@disk
        val ttl = if (summary.notice == null && !summary.sessionStale) summaryTtlMs else minOf(summaryTtlMs, 60_000L)
        put("summary:$key", CommentJson.summary(summary), ttl)
    }

    suspend fun getPage(key: String, providerId: String): NovelCommentPage? = disk {
        get("page:$key")?.let { CommentJson.page(it, providerId) }
    }

    suspend fun putPage(key: String, page: NovelCommentPage, isCurrent: () -> Boolean = { true }) = disk {
        if (!isCurrent()) return@disk
        put("page:$key", CommentJson.page(page), pageTtlMs)
    }

    internal suspend fun getProviderData(key: String): JSONObject? = disk { get("provider:$key") }

    internal suspend fun getProviderDataWithTtl(key: String): Pair<Long, JSONObject>? = disk {
        val stored = "provider:$key"
        val value = get(stored) ?: return@disk null
        val entry = entries.getValue(stored)
        (entry.ttl - (now() - entry.savedAt)) to value
    }

    internal suspend fun putProviderData(key: String, value: JSONObject, ttlMs: Long, isCurrent: () -> Boolean = { true }) =
        disk { if (isCurrent()) put("provider:$key", value, ttlMs) }

    internal suspend fun removePage(key: String) = disk {
        if (entries.remove("page:$key") != null) persist()
    }

    internal suspend fun invalidateProvider(providerId: String, clearMemory: () -> Unit) = disk {
        clearMemory()
        entries.keys.removeAll { stored ->
            val encoded = stored.substringAfter(':')
            runCatching { JSONArray(encoded).optString(1) == providerId }.getOrDefault(false)
        }
        persist()
        revisions.value = revisions.value + (providerId to (revision(providerId) + 1))
    }

    internal suspend fun removePages(providerId: String, bookId: String, chapterId: String) = disk {
        if (entries.keys.removeAll { it.startsWith("page:") &&
                commentPageMatches(it.removePrefix("page:"), providerId, bookId, chapterId)
            }) persist()
    }

    private fun <T> ignoreDiskFailure(block: () -> T): T? = try {
        block()
    } catch (_: java.io.IOException) {
        null
    } catch (_: org.json.JSONException) {
        null
    }

    private suspend fun <T> disk(block: () -> T): T = withContext(dispatcher) { synchronized(lock, block) }

    private fun get(key: String): JSONObject? {
        val entry = entries[key] ?: return null
        if (expired(entry)) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    private fun expired(entry: Entry): Boolean = now() - entry.savedAt !in 0 until entry.ttl

    private fun put(key: String, value: JSONObject, ttl: Long) {
        val bytes = entrySize(key, value)
        if (bytes > DISK_LIMIT) return
        entries[key] = Entry(now(), ttl, value, bytes)
        trim(entries)
        persist()
    }

    private fun persist() {
        ignoreDiskFailure {
            atomic.writeCommentArray(JSONArray(entries.map { (entryKey, entry) ->
                JSONObject().put("key", entryKey).put("savedAt", entry.savedAt)
                    .put("ttl", entry.ttl).put("value", entry.value)
            }))
        }
    }

    private fun read(): LinkedHashMap<String, Entry> {
        val loaded = LinkedHashMap<String, Entry>(16, 0.75f, true)
        ignoreDiskFailure {
            for (json in atomic.readCommentArray().objects()) {
                val key = json.stringOrNull("key") ?: continue
                val value = json.optJSONObject("value") ?: continue
                loaded[key] = Entry(json.optLong("savedAt"), json.optLong("ttl"), value, entrySize(key, value))
            }
            trim(loaded)
        }
        return loaded
    }

    private fun trim(values: LinkedHashMap<String, Entry>) {
        values.entries.removeAll { expired(it.value) }
        var bytes = values.values.sumOf { it.bytes.toLong() }
        val oldest = values.entries.iterator()
        while (values.size > maxEntries || bytes > DISK_LIMIT) {
            bytes -= oldest.next().value.bytes
            oldest.remove()
        }
    }

    private fun entrySize(key: String, value: JSONObject): Int =
        value.toString().toByteArray(Charsets.UTF_8).size + JSONObject.quote(key).toByteArray(Charsets.UTF_8).size + 100

    private companion object { const val DISK_LIMIT = 4 * 1024 * 1024 }
}

internal fun commentPageMatches(key: String, providerId: String, bookId: String, chapterId: String): Boolean {
    val parts = JSONArray(key)
    return parts.optString(1) == providerId && parts.optString(2) == bookId &&
        (parts.optString(0) == "book" || (parts.optString(0) in setOf("paragraph", "chapter") &&
            parts.optString(3) == chapterId))
}
