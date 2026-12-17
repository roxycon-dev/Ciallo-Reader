package com.example.data

import android.content.Context
import com.example.MainViewModel
import java.lang.ref.WeakReference
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WorkManager can finish after the dialog's Activity or process has gone away. Persist only
 * the selected user IDs under an opaque work key, never content, a PIN, or a grant.
 * A live local work always wins, including when the user recategorized it during a download.
 */
internal object DownloadPlacement {
    @Volatile private var session = WeakReference<MainViewModel>(null)

    fun bind(model: MainViewModel) { session = WeakReference(model) }

    fun access(context: Context): CoverAccess {
        val enabled = PrivacyManager(context).isEnabled()
        val live = session.get()?.takeIf { it.getApplication<android.app.Application>() === context.applicationContext }
        if (live != null && live.privacyModeEnabled.value == enabled) return live.categoryGrants()
        return CoverAccess(enabled, emptySet(), enabled && PreferencesManager(context).favoritesProtected)
    }

    private fun storage(context: Context) = context.getSharedPreferences("pending_shelf_placement", 0)

    private fun key(source: String, work: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(("${source.length}:$source$work").toByteArray())
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    suspend fun reserve(context: Context, source: String, work: String, ids: Set<Int>) = withContext(Dispatchers.IO) {
        if (!storage(context).edit().putString(key(source, work), ids.sorted().joinToString(",")).commit())
            throw CategoryDenied()
    }

    fun consumed(context: Context, book: Book) {
        val source = book.sourceId ?: return
        val work = book.comicId ?: return
        storage(context).edit().remove(key(source, work)).apply()
    }

    suspend fun place(
        context: Context, dao: BookDao, book: Book, access: CoverAccess,
        explicit: Set<Int>? = null,
    ): Book {
        val directory = dao.coverCategories()
        val source = book.sourceId
        val work = book.comicId
        val placement = if (source.isNullOrBlank() || work.isNullOrBlank()) explicit else {
            val existing = dao.coverArtworkBooks(source, work).filterNot { it.id == book.id }
            val policy = ShelfMembershipAccess(directory)
            if (existing.any { it.id in access.hiddenBookIds ||
                    access.privacyEnabled && !policy.allows(it, access.unlockedCategoryIds) })
                throw CategoryDenied()
            if (access.favoritesLocked && dao.isFavoriteWork(source, work)) throw CategoryDenied()
            val prior = existing.filter { it.isComic == book.isComic }
            when {
                prior.isNotEmpty() -> {
                    val first = prior.first()
                    // Normally migration and all writes keep a single work-wide set. A raw
                    // legacy insertion can leave split groups: don't move a hidden sibling
                    // or borrow its artwork. Continue only a uniquely matching group.
                    if (prior.all { it.sameShelfMembership(first) }) first.membershipIds
                    else prior.filter { it.sameShelfMembership(book) }.map { it.membershipIds }
                        .distinct().singleOrNull() ?: throw CategoryDenied()
                }
                explicit != null -> explicit
                else -> storage(context).getString(key(source, work), null)?.let { saved ->
                    if (saved.isEmpty()) emptySet() else saved.split(',').mapTo(linkedSetOf()) {
                        it.toIntOrNull()?.takeIf { id -> id > 0 } ?: throw CategoryDenied()
                    }
                }
            }
        }
        // A worker enqueued before v19 may not have a reservation. Never manufacture
        // membership links from a favorite or from the currently visible shelf tab.
        val ids = placement ?: firstPlacement(
            dao.categoryPreferences(CategoryBoard.SHELF.name)?.preferredId ?: -1,
            directory.filterNot { it.name == DEFAULT_CATEGORY }.mapTo(linkedSetOf()) { it.id },
        ).orEmpty()
        if (ids.isEmpty() && directory.isEmpty() && !access.privacyEnabled) return book
        val groups = CategoryStore.requirePlacement(ids, directory, access)
        return book.copy(category = groups.minByOrNull { it.id }?.name ?: DEFAULT_CATEGORY, categoryMemberships = groups)
    }
}
