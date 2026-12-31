package com.example.source

import android.content.Context
import java.math.BigDecimal

/** Same policy for downloaded comic directories and the spine of a locally built novel. */
internal object DownloadChapterOrder {
    private const val PREFS = "download_chapter_order"

    // Store a per-work preference. A title mentioning a number is not proof of reading order.
    private fun key(source: String, id: String) = "${source.length}:$source$id"

    fun byNumber(context: Context, source: String, id: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(key(source, id), false)

    fun numberedWorks(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.filterValues { it == true }.keys

    fun byNumber(numbered: Set<String>, source: String, id: String): Boolean = key(source, id) in numbered

    fun setByNumber(context: Context, source: String, id: String, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (enabled) putBoolean(key(source, id), true) else remove(key(source, id))
        }.apply()
    }

    private data class Numbered(val index: Int, val number: BigDecimal, val part: Int)

    /** Only permute numbered slots within a volume. Keep prologues, extras and ties in place. */
    fun <T> sort(items: List<T>, title: (T) -> String, volume: (T) -> String?): List<T> {
        if (items.size < 2) return items
        val groups = mutableMapOf<Pair<String?, BigDecimal?>, MutableList<Numbered>>()
        items.forEachIndexed { index, item ->
            val order = ComicChapterTitle.shelfOrder(title(item))
            val number = order.chapter ?: return@forEachIndexed
            val group = volume(item)?.trim()?.ifBlank { null } to order.volume
            groups.getOrPut(group) { mutableListOf() }.add(Numbered(index, number, order.part))
        }
        val sorted = items.toMutableList()
        groups.values.forEach { entries ->
            val sequence = entries.sortedWith(compareBy<Numbered> { it.number }.thenBy { it.part })
            entries.forEachIndexed { i, entry -> sorted[entry.index] = items[sequence[i].index] }
        }
        return sorted
    }
}
