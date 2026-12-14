package com.example.source.js

/**
 * Hooks receive the book and chapter as well as the URL. Different chapters can serve the
 * same CDN path with different headers. Keep both URL forms scoped to one chapter, and evict
 * both together. One instance belongs to one source/login, never to the process.
 */
internal class JsChapterImageCache(private val capacity: Int = 1024) {
    data class Config(
        val originalUrl: String,
        val finalUrl: String,
        val headers: Map<String, String>,
        val modifyCode: String? = null,
        val nl: String? = null,
    )

    private data class Key(val chapter: String, val url: String)
    private val originals = LinkedHashMap<Key, Config>(128, 0.75f, true)
    private val resolved = HashMap<Key, Key>()

    init { require(capacity > 0) }

    @Synchronized
    fun original(chapter: String, url: String): Config? = originals[Key(chapter, url)]

    @Synchronized
    fun resolved(chapter: String, url: String): Config? = resolved[Key(chapter, url)]?.let(originals::get)

    @Synchronized
    fun put(chapter: String, config: Config) {
        val key = Key(chapter, config.originalUrl)
        removeKey(key)
        originals[key] = config
        resolved[Key(chapter, config.finalUrl)] = key
        while (originals.size > capacity) removeKey(originals.keys.first())
    }

    private fun removeKey(key: Key) {
        val old = originals.remove(key) ?: return
        val alias = Key(key.chapter, old.finalUrl)
        if (resolved[alias] == key) resolved.remove(alias)
    }

    @Synchronized
    fun remove(chapter: String, url: String) = removeKey(Key(chapter, url))

    /** Only the lazy gallery API lacks a chapter id. Its page URL is the chapter identity. */
    @Synchronized
    fun gallery(url: String): Config? =
        originals[Key("$url\u0001", url)] ?: originals.values.firstOrNull { it.finalUrl == url }

    @Synchronized
    fun clear() {
        originals.clear()
        resolved.clear()
    }
}
