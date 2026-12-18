package com.example.library

import android.content.Context
import com.example.source.BookSource
import com.example.source.isComicSource
import com.example.source.isNovelSource

/** Main library preference, deliberately independent of SourceManager's active transport. */
internal sealed class LibrarySearchSelection(val kind: String) {
    data class Aggregate(private val category: String) : LibrarySearchSelection(category)
    data class Single(private val category: String, val sourceId: String) : LibrarySearchSelection(category) {
        fun findIn(sources: List<BookSource>): BookSource? =
            sources.firstOrNull { it.id == sourceId && LibrarySearchSelection.kindOf(it) == kind }
    }

    fun encode(): String = when (this) {
        is Aggregate -> "aggregate:$kind"
        is Single -> "source:$kind:$sourceId"
    }

    companion object {
        const val COMIC = "comic"
        const val NOVEL = "novel"

        fun decode(value: String?): LibrarySearchSelection? {
            val fields = value?.split(':', limit = 3) ?: return null
            val kind = fields.getOrNull(1)?.takeIf { it == COMIC || it == NOVEL } ?: return null
            return when {
                fields[0] == "aggregate" && fields.size == 2 -> Aggregate(kind)
                fields[0] == "source" && fields.size == 3 ->
                    fields[2].takeIf { it.isNotBlank() && it == it.trim() }?.let { Single(kind, it) }
                else -> null
            }
        }

        fun kindOf(source: BookSource): String? {
            if (!source.capabilities.supportSearch || source.capabilities.environmentOnly) return null
            return when {
                source.isNovelSource -> NOVEL
                source.isComicSource -> COMIC
                else -> null
            }
        }
    }
}

internal class LibrarySearchSelectionStore(context: Context) {
    private val prefs = context.getSharedPreferences("library_search_selection", Context.MODE_PRIVATE)

    fun load(): LibrarySearchSelection? = LibrarySearchSelection.decode(prefs.getString("last_manual", null))

    fun save(selection: LibrarySearchSelection) {
        prefs.edit().putString("last_manual", selection.encode()).apply()
    }
}
