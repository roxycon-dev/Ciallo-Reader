package com.example.library

import android.content.Context
import androidx.room.withTransaction
import com.example.MainViewModel
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.CategoryEntity
import com.example.data.PrivacyManager
import com.example.data.ShelfMembershipAccess
import com.example.download.DownloadManager
import com.example.download.DownloadTaskEntity
import com.example.source.SearchBook
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

/** Work-level download indicators cannot distinguish a public copy from a
 * restricted copy. Suppress ambiguous indicators; never change the job ledger. */
internal class LibraryPublication(
    rows: List<Book>, categories: List<CategoryEntity>, privacy: Boolean, unlocked: Set<Int>,
) {
    private val blockedWorks = hashSetOf<Pair<String, String>>()
    private val blockedPaths = hashSetOf<String>()
    val visible: List<Book>

    init {
        val policy = ShelfMembershipAccess(categories)
        val restricted = if (!privacy) emptyList() else rows.filterNot { policy.allows(it, unlocked) }
        for (book in restricted) {
            if (!book.sourceId.isNullOrBlank() && !book.comicId.isNullOrBlank())
                blockedWorks += book.sourceId to book.comicId
            if (book.filePath.isNotBlank()) blockedPaths += book.filePath.removePrefix("file://")
        }
        val hidden = restricted.mapTo(hashSetOf()) { it.id }
        visible = if (hidden.isEmpty()) rows else rows.filter {
            it.id !in hidden && it.filePath.removePrefix("file://") !in blockedPaths &&
                (it.sourceId.orEmpty() to it.comicId.orEmpty()) !in blockedWorks
        }
    }

    fun allows(book: SearchBook): Boolean = (book.sourceId to book.id) !in blockedWorks

    fun allows(task: DownloadTaskEntity): Boolean =
        task.filePath.removePrefix("file://") !in blockedPaths &&
            (task.sourceId to DownloadManager.originalBookId(task.id, task.sourceId)) !in blockedWorks
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun libraryPublications(
    context: Context, db: AppDatabase, host: StateFlow<WeakReference<MainViewModel>?>,
): Flow<LibraryPublication?> {
    val grants = host.flatMapLatest { ref ->
        val model = ref?.get()
        if (model == null) flowOf(PrivacyManager(context).isEnabled() to emptySet<Int>())
        else combine(model.privacyModeEnabled, model.unlockedCategoryIds) { enabled, ids -> enabled to ids }
    }
    return combine(db.bookDao().getAllBooks(), db.bookDao().getAllCategories(), grants) { rows, groups, grant ->
        if (grant.first && groups.isEmpty()) null else LibraryPublication(rows, groups, grant.first, grant.second)
    }.catch { emit(null) }.flowOn(Dispatchers.Default)
}

internal suspend fun visibleLocalNovel(
    context: Context, db: AppDatabase, model: MainViewModel?, book: SearchBook,
): Book? = db.withTransaction {
    val dao = db.bookDao()
    val row = dao.getBookBySourceResource(book.sourceId, book.id) ?: return@withTransaction null
    val policy = ShelfMembershipAccess(dao.coverCategories())
    val privacy = model?.privacyModeEnabled?.value ?: PrivacyManager(context).isEnabled()
    row.takeIf { !it.isComic && (!privacy || policy.allows(it, model?.unlockedCategoryIds?.value.orEmpty())) }
}
