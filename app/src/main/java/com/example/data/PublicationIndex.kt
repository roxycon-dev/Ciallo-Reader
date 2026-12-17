package com.example.data

import com.example.data.favorite.favoriteKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * A privacy projection, never a content cache. No title, file path, artwork, notes
 * or text. Every local copy counts, even if pending deletion temporarily hides it
 * from the UI. Resolve stable keys only; never infer ownership from matching titles.
 */
internal class PublicationIndex private constructor(
    private val byId: Map<Int, Location?>,
    private val byWork: Map<String, List<Location?>>,
    private val favorites: Set<String>,
) {
    private data class Location(
        val requiredLocks: Set<Int>, val comic: Boolean, val work: String?,
    ) {
        fun visible(unlocked: Set<Int>) = unlocked.containsAll(requiredLocks)
    }

    val hasPrivateCopies: Boolean = byId.values.any { it == null || it.requiredLocks.isNotEmpty() }

    fun allowsLocal(
        id: Int, comic: Boolean, unlocked: Set<Int> = emptySet(), favoritesLocked: Boolean = false,
    ): Boolean {
        val row = byId[id] ?: return false
        return row.comic == comic && row.visible(unlocked) &&
            !(favoritesLocked && row.work in favorites)
    }

    fun allowsOnline(
        key: String, unlocked: Set<Int> = emptySet(), favoritesLocked: Boolean = false,
    ): Boolean {
        if (favoritesLocked && key in favorites) return false
        return byWork[key].orEmpty().all { it != null && it.visible(unlocked) }
    }

    companion object {
        fun build(
            books: List<Book>, categories: List<CategoryEntity>, favoriteKeys: List<String>,
        ): PublicationIndex? {
            if (categories.isEmpty()) return null
            val access = ShelfMembershipAccess(categories)
            val byId = HashMap<Int, Location?>()
            val byWork = HashMap<String, MutableList<Location?>>()
            val copies = books.groupingBy { it.id }.eachCount()
            for (book in books) {
                val locks = if (book.id > 0 && copies[book.id] == 1) access.requiredLocks(book) else null
                val source = book.sourceId
                val work = book.comicId
                val key = if (source.isNullOrBlank() || work.isNullOrBlank()) null else favoriteKey(source, work)
                val location = locks?.let { Location(it, book.isComic, key) }
                byId[book.id] = location
                if (key != null) byWork.getOrPut(key) { mutableListOf() }.add(location)
            }
            return PublicationIndex(byId, byWork, favoriteKeys.toSet())
        }
    }
}

/** Empty from a cold Room flow means loaded-empty. null means not loaded, no active
 * consumer, or unavailable. A new visit cannot use a prior session's cached index. */
internal fun publicationIndexFlow(
    scope: CoroutineScope, books: Flow<List<Book>>, categories: Flow<List<CategoryEntity>>,
    favorites: Flow<List<String>>,
): StateFlow<PublicationIndex?> = combine(books, categories, favorites) { rows, groups, keys ->
    PublicationIndex.build(rows, groups, keys)
}.catch {
    emit(null)
}.flowOn(Dispatchers.Default).stateIn(
    scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), null,
)
