package com.example

import com.example.data.*
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import com.example.source.SearchBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class CategoryPrompt(
    val board: CategoryBoard,
    val memberships: List<Set<Int>>,
    val creating: Boolean,
    val grants: CoverAccess,
) {
    val reply = CompletableDeferred<MembershipDelta?>()
}

/** One dialog across navigation and rotation. Its continuation, not the UI, owns the pending action. */
internal class CategoryCoordinator(
    private val scope: CoroutineScope,
    private val db: AppDatabase,
    private val grants: CategoryGrants,
    private val report: (String) -> Unit,
) {
    val store = CategoryStore(db, grants)
    val preferences = db.bookDao().observeCategoryPreferences()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val ranks = db.bookDao().observeCategoryWorkRanks()
        .stateIn(scope, SharingStarted.WhileSubscribed(0, 0), emptyList())
    val prompt = MutableStateFlow<CategoryPrompt?>(null)
    private val dialogMutex = Mutex()

    fun action(block: suspend CategoryStore.() -> Unit) = scope.launch {
        try { store.block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { report((failure as? CategoryDenied)?.message ?: tr("分类设置失败，请重试")) }
    }

    fun save(board: CategoryBoard, change: (CategoryPreferences) -> CategoryPreferences) {
        action { changePrefs(board, change) }
    }

    /** Only a successful new import can move the shelf. Duplicate selections retain
     * the book's previous memberships and never redirect the user to an empty tab. */
    fun revealImport(book: Book) = action {
        val live = db.bookDao().getBookById(book.id) ?: return@action
        if (live.filePath != book.filePath || live.addedTime != book.addedTime ||
            !live.sameShelfMembership(book)) return@action
        val destinations = live.membershipIds.ifEmpty { setOf(0) }
        if (prefs(CategoryBoard.SHELF).activeId !in destinations) {
            changePrefs(CategoryBoard.SHELF) { prefs ->
                if (prefs.activeId in destinations) prefs else prefs.copy(activeId = destinations.min())
            }
        }
    }

    private suspend fun ask(
        board: CategoryBoard, memberships: List<Set<Int>>, creating: Boolean = false,
    ): MembershipDelta? = dialogMutex.withLock {
        val access = grants()
        if (board == CategoryBoard.FAVORITES && access.favoritesLocked) throw CategoryDenied()
        val request = CategoryPrompt(board, memberships, creating, access)
        prompt.value = request
        try {
            request.reply.await()?.also { if (access != grants()) throw CategoryDenied() }
        } finally {
            prompt.compareAndSet(request, null)
        }
    }

    suspend fun first(
        board: CategoryBoard, explicit: String? = null, forceAsk: Boolean = false,
    ): Set<Int>? {
        val access = grants()
        if (board == CategoryBoard.FAVORITES && access.favoritesLocked) throw CategoryDenied()
        val options = store.groups(board)
        val users = options.filterNot { it.system }
        val preferred = store.prefs(board).preferredId
        val blockedTarget = access.privacyEnabled && options.any {
            it.selectionId == preferred && it.protected && it.id !in access.unlockedCategoryIds
        }
        val choice = when {
            explicit == DEFAULT_CATEGORY -> emptySet()
            !explicit.isNullOrBlank() -> setOf(users.singleOrNull { it.name == explicit }?.id ?: throw CategoryDenied())
            forceAsk || (blockedTarget && users.isNotEmpty()) -> null
            else -> firstPlacement(preferred, users.mapTo(linkedSetOf()) { it.id })
        }
        val resolved = choice ?: ask(board, listOf(emptySet()), creating = true)?.add ?: return null
        if (board == CategoryBoard.SHELF) CategoryStore.requirePlacement(resolved, db.bookDao().coverCategories(), grants())
        return resolved
    }

    fun edit(
        selectedBooks: List<Book> = emptyList(), selectedFavorites: List<FavoriteEntity> = emptyList(),
        direct: MembershipDelta? = null, onSaved: ((String, () -> Unit) -> Unit)? = null,
        onDone: () -> Unit = {},
    ) {
        if (selectedBooks.isEmpty() == selectedFavorites.isEmpty()) return
        val board = if (selectedBooks.isEmpty()) CategoryBoard.FAVORITES else CategoryBoard.SHELF
        action {
            val inputs = selectedBooks.map { it.membershipIds } + selectedFavorites.map { it.membershipIds }
            val change = direct ?: ask(board, inputs) ?: return@action
            // A drop onto a label appends to that category's own baseline, even
            // when no one has manually ordered that target before.
            val appendTo = direct?.add?.singleOrNull()
            val edit = if (board == CategoryBoard.SHELF) editBooks(selectedBooks, change, appendTo)
                else editFavorites(selectedFavorites, change, appendTo)
            onDone()
            if (edit.books.isNotEmpty() || edit.favorites.isNotEmpty()) {
                onSaved?.invoke(tr("分类已更新")) { action { undo(edit) } }
            }
        }
    }

    /** Check for an existing work before asking, and again before enqueueing after the dialog. */
    suspend fun prepareDownload(context: android.content.Context, book: SearchBook): Boolean {
        val access = grants()
        val source = book.sourceId
        val comic = book.id
        try {
            store.authorizeWork(source, comic, access)
            if (db.bookDao().getBookBySourceResource(source, comic) != null) return grants() == access
            val ids = first(CategoryBoard.SHELF) ?: return false
            if (access != grants()) throw CategoryDenied()
            store.authorizeWork(source, comic, access)
            DownloadPlacement.reserve(context, source, comic, ids)
            return true
        } catch (denied: CategoryDenied) {
            report(denied.message.orEmpty())
            return false
        }
    }
}
