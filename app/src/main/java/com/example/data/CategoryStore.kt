package com.example.data

import androidx.room.withTransaction
import com.example.data.favorite.FavoriteCategoryEntity
import com.example.data.favorite.FavoriteEntity
import com.example.i18n.tr
import kotlinx.coroutines.sync.withLock

internal typealias CategoryGrants = () -> CoverAccess

internal class CategoryDenied(message: String = tr("分类已更改或已锁定，请重新选择")) : IllegalStateException(message)

private fun ensureCategory(ok: Boolean) {
    if (!ok) throw CategoryDenied()
}

internal data class CategoryUndo(
    val books: List<Pair<Book, Set<Int>>> = emptyList(),
    val favorites: List<Pair<FavoriteEntity, Set<Int>>> = emptyList(),
    val epoch: Long = ContentMutationGate.epoch,
)

/**
 * All UI category mutations enter through this boundary. Never trust a cached chip's name,
 * a collapsed comic card's chapter count, or the PIN state when a menu first opened.
 */
internal class CategoryStore(private val db: AppDatabase, private val grants: CategoryGrants) {
    private val books = db.bookDao()
    private val favorites = db.favoriteDao()

    private suspend fun <T> write(board: CategoryBoard, block: suspend (CoverAccess) -> T): T {
        val generation = ContentMutationGate.epoch
        return ContentMutationGate.mutex.withLock {
            db.withTransaction {
                val access = grants()
                ensureCategory(generation == ContentMutationGate.epoch)
                if (board == CategoryBoard.FAVORITES) ensureCategory(!access.favoritesLocked)
                val result = block(access)
                // Throw to roll back even when a relock occurs after the final DAO write.
                ensureCategory(access == grants() && generation == ContentMutationGate.epoch)
                result
            }
        }
    }

    suspend fun prefs(board: CategoryBoard) =
        books.categoryPreferences(board.name) ?: CategoryPreferences(board.name)

    suspend fun groups(board: CategoryBoard): List<CategoryItem> = when (board) {
        CategoryBoard.SHELF -> books.coverCategories().map { it.item() }
        CategoryBoard.FAVORITES -> favorites.favoriteCategoriesSync().map { it.item() }
    }.sortedWith(compareByDescending<CategoryItem> { it.system }.thenBy { it.order }.thenBy { it.id })

    private fun checkGroup(item: CategoryItem, access: CoverAccess) {
        ensureCategory(!access.privacyEnabled || !item.protected || item.id in access.unlockedCategoryIds)
    }

    private suspend fun current(board: CategoryBoard, target: CategoryItem, access: CoverAccess): CategoryItem {
        val live = groups(board).singleOrNull { it.id == target.id && it.name == target.name } ?: throw CategoryDenied()
        checkGroup(live, access)
        return live
    }

    suspend fun changePrefs(board: CategoryBoard, change: (CategoryPreferences) -> CategoryPreferences) =
        write(board) { access ->
            val old = prefs(board)
            val next = change(old)
            ensureCategory(next.board == board.name)
            val options = groups(board)
            if (next.preferredId != old.preferredId && next.preferredId >= 0)
                checkGroup(options.singleOrNull { it.selectionId == next.preferredId } ?: throw CategoryDenied(), access)
            if (next.activeId != old.activeId)
                checkGroup(options.singleOrNull { it.selectionId == next.activeId } ?: throw CategoryDenied(), access)
            books.putCategoryPreferences(next)
        }

    private fun validateName(raw: String, options: List<CategoryItem>): String {
        val name = raw.trim()
        if (name.isBlank() || name in setOf(DEFAULT_CATEGORY, "全部", "未分类") ||
            options.any { it.name.equals(name, ignoreCase = true) })
            throw CategoryDenied(tr("分类名已存在或不可用"))
        return name
    }

    suspend fun create(board: CategoryBoard, raw: String): CategoryItem = write(board) {
        val options = groups(board)
        val name = validateName(raw, options)
        val order = (options.filterNot { it.system }.maxOfOrNull { it.order } ?: -1).let { last ->
            if (last < Int.MAX_VALUE) last + 1 else {
                val ordered = options.filterNot { it.system }
                ordered.forEachIndexed { i, item -> update(board, item.copy(order = i)) }
                ordered.size
            }
        }
        val id = when (board) {
            CategoryBoard.SHELF -> books.insertCategory(CategoryEntity(name = name, sortOrder = order))
            CategoryBoard.FAVORITES -> favorites.insertFavoriteCategory(FavoriteCategoryEntity(name, order))
        }
        ensureCategory(id > 0L)
        groups(board).single { it.id.toLong() == id }
    }

    private suspend fun update(board: CategoryBoard, item: CategoryItem) {
        when (board) {
            CategoryBoard.SHELF -> {
                val row = books.getCategoryById(item.id) ?: throw CategoryDenied()
                books.updateCategory(row.copy(name = item.name, sortOrder = item.order,
                    sortMode = item.mode, descending = item.descending))
            }
            CategoryBoard.FAVORITES -> {
                val row = favorites.favoriteCategoriesSync().singleOrNull { it.id == item.id } ?: throw CategoryDenied()
                favorites.updateFavoriteCategory(row.copy(name = item.name, sortOrder = item.order,
                    sortMode = item.mode, descending = item.descending))
            }
        }
    }

    suspend fun sort(board: CategoryBoard, target: CategoryItem, mode: String, descending: Boolean) =
        write(board) { access ->
            update(board, current(board, target, access).copy(mode = mode, descending = descending))
        }

    /** Absolute position in groups(board), including the fixed system row. A drag may
     * have outlived another edit; never apply its visual index to a different order. */
    suspend fun move(board: CategoryBoard, target: CategoryItem, toIndex: Int, expectedIds: List<Int>? = null) =
        write(board) { access -> moveInside(board, target, access, expectedIds) { toIndex } }

    suspend fun reorder(board: CategoryBoard, target: CategoryItem, direction: Int) = write(board) { access ->
        ensureCategory(direction == -1 || direction == 1)
        moveInside(board, target, access, null) { it + direction }
    }

    private suspend fun moveInside(
        board: CategoryBoard, target: CategoryItem, access: CoverAccess, expectedIds: List<Int>?,
        destination: (Int) -> Int,
    ) {
        val rows = groups(board)
        ensureCategory(expectedIds == null || rows.map { it.id } == expectedIds)
        val from = rows.indexOfFirst { it.id == target.id && it.name == target.name }
        ensureCategory(from >= 0)
        val to = destination(from)
        ensureCategory(to in rows.indices)
        val span = minOf(from, to)..maxOf(from, to)
        for (i in span) {
            ensureCategory(!rows[i].system)
            checkGroup(rows[i], access)
        }
        if (from == to) return
        // Re-use the occupied ranks instead of renumbering a protected row outside the span.
        val order = rows.toMutableList().apply { add(to, removeAt(from)) }
        val ranks = span.map { rows[it].order }
        if (ranks.distinct().size == ranks.size) {
            for (i in span) update(board, order[i].copy(order = rows[i].order))
        } else {
            // Legacy backups may contain tied ranks. Repair only with full access.
            val users = order.filterNot { it.system }
            users.forEach { checkGroup(it, access) }
            users.forEachIndexed { i, item -> if (item.order != i) update(board, item.copy(order = i)) }
        }
        ensureCategory(groups(board).map { it.id } == order.map { it.id })
    }

    suspend fun rename(board: CategoryBoard, target: CategoryItem, raw: String) = write(board) { access ->
        val live = current(board, target, access)
        ensureCategory(!live.system)
        val name = validateName(raw, groups(board).filterNot { it.id == live.id })
        if (board == CategoryBoard.SHELF) {
            val affected = books.categoryBookIds(live.id).chunked(500).flatMap { books.bookRowsByIds(it) }
            val locks = ShelfMembershipAccess(books.coverCategories())
            affected.forEach { authorizeBook(it.materialize(), locks, access) }
            update(board, live.copy(name = name))
            affected.filter { it.book.category == live.name }.map { it.book.id }.chunked(500)
                .forEach { books.projectBookCategory(it, name) }
        } else {
            authorizeFavoriteGroup(live, access)
            favorites.renameFavoriteCategoryCascade(live.name, name)
        }
    }

    suspend fun delete(board: CategoryBoard, target: CategoryItem) = write(board) { access ->
        val live = current(board, target, access)
        ensureCategory(!live.system && !(live.protected && access.privacyEnabled))
        if (board == CategoryBoard.SHELF) {
            val directory = books.coverCategories()
            val locks = ShelfMembershipAccess(directory)
            val affected = books.categoryBookIds(live.id).chunked(500)
                .flatMap { books.bookRowsByIds(it) }.map { it.materialize() }
            affected.forEach { row ->
                authorizeBook(row, locks, access)
                requirePlacement(row.membershipIds - live.id, directory, access)
            }
            books.deleteCategory(directory.single { it.id == live.id })
            affected.groupBy { row ->
                row.categoryMemberships.orEmpty().filterNot { it.id == live.id }.minByOrNull { it.id }?.name
                    ?: DEFAULT_CATEGORY
            }.forEach { (name, rows) ->
                rows.map { it.id }.chunked(500).forEach { books.projectBookCategory(it, name) }
            }
        } else {
            authorizeFavoriteGroup(live, access)
            favorites.deleteFavoriteCategoryAndRetag(live.name, DEFAULT_CATEGORY)
        }
        books.clearCategoryWorkRanks(board.name, live.selectionId)
        val old = prefs(board)
        books.putCategoryPreferences(old.copy(
            preferredId = if (old.preferredId == live.id) -1 else old.preferredId,
            activeId = if (old.activeId == live.id) 0 else old.activeId,
        ))
        groups(board).filterNot { it.system }.forEachIndexed { i, item ->
            if (item.order != i) update(board, item.copy(order = i))
        }
    }

    // A favorite hidden by a private local work must not be editable indirectly
    // via rename/delete on a group it shares with a public favorite.
    private suspend fun authorizeFavoriteGroup(group: CategoryItem, access: CoverAccess) {
        if (!access.privacyEnabled && access.hiddenBookIds.isEmpty()) return
        val affected = favorites.allFavoritesSync().asSequence().filter { it.inCategory(group.name) }
            .map { it.sourceId to it.comicId }.toHashSet()
        if (affected.isEmpty()) return
        val policy = ShelfMembershipAccess(books.coverCategories())
        books.getAllBooksSync().forEach { row ->
            if (!row.sourceId.isNullOrBlank() && !row.comicId.isNullOrBlank() &&
                row.sourceId to row.comicId in affected) authorizeBook(row, policy, access)
        }
    }

    private suspend fun authorizeBook(book: Book, locks: ShelfMembershipAccess, access: CoverAccess) {
        ensureCategory(book.id !in access.hiddenBookIds)
        val required = locks.requiredLocks(book) ?: throw CategoryDenied()
        ensureCategory(!access.privacyEnabled || access.unlockedCategoryIds.containsAll(required))
    }

    suspend fun authorizeWork(source: String, comic: String, access: CoverAccess) {
        val locks = ShelfMembershipAccess(books.coverCategories())
        books.coverArtworkBooks(source, comic).forEach { authorizeBook(it, locks, access) }
    }

    suspend fun <T> favoriteWrite(works: List<Pair<String, String>>, block: suspend () -> T): T =
        write(CategoryBoard.FAVORITES) { access ->
            works.distinct().forEach { (source, comic) -> authorizeWork(source, comic, access) }
            block()
        }

    private data class OrderEntry(val key: String, val readable: Boolean)

    private suspend fun orderedWorks(
        board: CategoryBoard, group: CategoryItem, ranks: List<CategoryWorkRank>, access: CoverAccess,
    ): List<OrderEntry> {
        val directory = books.coverCategories()
        val policy = ShelfMembershipAccess(directory)
        val all = books.getAllBooksSync()
        fun visible(row: Book) = row.id !in access.hiddenBookIds &&
            (!access.privacyEnabled || policy.allows(row, access.unlockedCategoryIds))
        val restrictedWorks = all.filterNot(::visible).mapNotNull {
            val source = it.sourceId?.takeIf(String::isNotBlank)
            val comic = it.comicId?.takeIf(String::isNotBlank)
            if (source == null || comic == null) null else remoteWorkOrderKey(source, comic)
        }.toHashSet()
        return if (board == CategoryBoard.SHELF) {
            val grouped = all.filter { it.inCategory(group.name) }.groupBy { it.orderKey() }
            val representatives = grouped.values.map { it.minBy(Book::id) }
            workOrder(representatives, ranks, group.mode == SHELF_MANUAL && group.descending,
                Book::orderKey, shelfLegacyOrder, shelfArrivalOrder).map { book ->
                val key = book.orderKey()
                OrderEntry(key, key !in restrictedWorks && grouped.getValue(key).all(::visible))
            }
        } else {
            val candidates = favorites.allFavoritesSync().filter { it.inCategory(group.name) }
            workOrder(candidates, ranks, group.mode == FAVORITES_MANUAL && group.descending,
                FavoriteEntity::orderKey, favoriteLegacyOrder, favoriteArrivalOrder).map {
                OrderEntry(it.orderKey(), it.orderKey() !in restrictedWorks)
            }
        }
    }

    suspend fun reorderWorks(
        board: CategoryBoard, group: CategoryItem, expected: List<String>, picked: Set<String>, drop: WorkInsertion,
        initialAccess: CoverAccess, initialEpoch: Long,
    ) = write(board) { access ->
        ensureCategory(initialAccess == access && initialEpoch == ContentMutationGate.epoch)
        val live = current(board, group, access)
        ensureCategory(live.mode == if (board == CategoryBoard.SHELF) SHELF_MANUAL else FAVORITES_MANUAL)
        val order = orderedWorks(board, live, books.categoryWorkRanks(board.name, live.selectionId), access)
        val visible = order.filter(OrderEntry::readable).map(OrderEntry::key)
        ensureCategory(visible == expected)
        val moved = insertWorkBlock(visible, picked, drop) ?: throw CategoryDenied()
        if (moved != visible) {
            val next = moved.iterator()
            saveOrder(board, live.selectionId, order.map { if (it.readable) next.next() else it.key })
        }
    }

    private suspend fun saveOrder(board: CategoryBoard, categoryId: Int, keys: List<String>) {
        books.clearCategoryWorkRanks(board.name, categoryId)
        keys.mapIndexed { rank, key -> CategoryWorkRank(board.name, categoryId, key, rank) }
            .chunked(400).forEach { books.putCategoryWorkRanks(it) }
    }

    /** Membership moves also append to the target's existing manual order, even if the
     * current display is time/title. Freeze its pre-existing unranked arrivals first. */
    private suspend fun rankMembershipEdits(
        board: CategoryBoard, beforeAfter: List<Triple<String, Set<Int>, Set<Int>>>, access: CoverAccess, seedId: Int?,
    ) {
        val groups = groups(board).associateBy { it.selectionId }
        fun effective(ids: Set<Int>) = ids.ifEmpty { setOf(0) }
        val touched = beforeAfter.flatMap { (_, before, after) ->
            val a = effective(before); val b = effective(after)
            (a - b) + (b - a)
        }.distinct()
        for (id in touched) {
            val ranks = books.categoryWorkRanks(board.name, id)
            if (ranks.isEmpty() && id != seedId) continue
            val group = groups[id] ?: continue
            val removals = beforeAfter.filter { (_, before, after) -> id in effective(before) && id !in effective(after) }
                .mapTo(hashSetOf()) { it.first }
            val additions = beforeAfter.filter { (_, before, after) -> id !in effective(before) && id in effective(after) }
                .map { it.first }.distinct()
            if (additions.isEmpty()) {
                removals.toList().chunked(400).forEach { books.removeCategoryWorkRanks(board.name, id, it) }
            } else {
                val old = orderedWorks(board, group, ranks, access).map { it.key }.filterNot { it in removals || it in additions }
                saveOrder(board, id, old + additions)
            }
        }
    }

    suspend fun removeBooksFromGroup(group: CategoryItem, selected: List<Book>) =
        write(CategoryBoard.SHELF) { access ->
            val live = current(CategoryBoard.SHELF, group, access)
            ensureCategory(!live.system && selected.all { live.id in it.membershipIds })
            applyBooks(selected, access) { it.membershipIds - live.id }
        }

    suspend fun removeFavoritesFromGroup(group: CategoryItem, selected: List<FavoriteEntity>) =
        write(CategoryBoard.FAVORITES) { access ->
            val live = current(CategoryBoard.FAVORITES, group, access)
            ensureCategory(!live.system && selected.all { live.id in it.membershipIds })
            applyFavorites(selected, access) { it.membershipIds - live.id }
        }

    suspend fun editBooks(selected: List<Book>, change: MembershipDelta, appendTo: Int? = null): CategoryUndo =
        write(CategoryBoard.SHELF) { access ->
            applyBooks(selected, access, appendTo) { change.apply(it.membershipIds) }
        }

    private suspend fun applyBooks(
        selected: List<Book>, access: CoverAccess, appendTo: Int? = null, target: (Book) -> Set<Int>,
    ): CategoryUndo {
        ensureCategory(selected.isNotEmpty())
        val directory = books.coverCategories()
        val locks = ShelfMembershipAccess(directory)
        val byId = selected.associateBy { it.id }
        val initial = byId.keys.chunked(500).flatMap { books.bookRowsByIds(it) }.map { it.materialize() }
        ensureCategory(initial.size == byId.size)
        val works = linkedSetOf<Pair<String, String>>()
        val changed = linkedMapOf<Int, Book>()
        val inputOrder = selected.withIndex().associate { it.value.id to it.index }
        for (row in initial.sortedBy { inputOrder.getValue(it.id) }) {
            val original = byId.getValue(row.id)
            ensureCategory(row.filePath == original.filePath && row.addedTime == original.addedTime &&
                row.sourceId == original.sourceId && row.comicId == original.comicId && row.sameShelfMembership(original))
            val source = row.sourceId
            val comic = row.comicId
            if (row.isComic && !source.isNullOrBlank() && !comic.isNullOrBlank()) {
                if (!works.add(source to comic)) continue
                val chapters = books.downloadedComicChapters(source, comic)
                ensureCategory(chapters.all { it.sameShelfMembership(row) })
                chapters.forEach { changed[it.id] = it }
            } else changed[row.id] = row
        }
        changed.values.forEach { authorizeBook(it, locks, access) }
        val undo = mutableListOf<Pair<Book, Set<Int>>>()
        rankMembershipEdits(CategoryBoard.SHELF, changed.values.map {
            Triple(it.orderKey(), it.membershipIds, target(it))
        }, access, appendTo)
        val batches = changed.values.groupBy { target(it) }
        for ((ids, rows) in batches) {
            val members = requirePlacement(ids, directory, access)
            val projected = members.minByOrNull { it.id }?.name ?: DEFAULT_CATEGORY
            val edits = rows.filter { it.membershipIds != ids }
            if (edits.isEmpty()) continue
            books.setBookGroups(edits.map { it.id }, members)
            edits.forEach { undo += it.copy(category = projected, categoryMemberships = members) to it.membershipIds }
        }
        return CategoryUndo(books = undo)
    }

    suspend fun editFavorites(selected: List<FavoriteEntity>, change: MembershipDelta, appendTo: Int? = null): CategoryUndo =
        write(CategoryBoard.FAVORITES) { access ->
            applyFavorites(selected, access, appendTo) { change.apply(it.membershipIds) }
        }

    private suspend fun applyFavorites(
        selected: List<FavoriteEntity>, access: CoverAccess, appendTo: Int? = null, target: (FavoriteEntity) -> Set<Int>,
    ): CategoryUndo {
        ensureCategory(selected.isNotEmpty())
        val options = favorites.favoriteCategoriesSync()
        val undo = mutableListOf<Pair<FavoriteEntity, Set<Int>>>()
        val membershipEdits = mutableListOf<Triple<String, Set<Int>, Set<Int>>>()
        for (snapshot in selected.distinctBy { it.sourceId to it.comicId }) {
            val row = favorites.favorite(snapshot.sourceId, snapshot.comicId) ?: throw CategoryDenied()
            ensureCategory(row.sameFavoriteMembership(snapshot))
            authorizeWork(row.sourceId, row.comicId, access)
            val ids = target(row)
            val members = options.filterTo(linkedSetOf()) { it.name != DEFAULT_CATEGORY && it.id in ids }
            ensureCategory(members.size == ids.size)
            if (row.membershipIds == ids) continue
            membershipEdits += Triple(row.orderKey(), row.membershipIds, ids)
            // Write only after authorization of the full batch.

            undo += row.copy(categoryName = members.minByOrNull { it.id }?.name ?: DEFAULT_CATEGORY,
                categoryMemberships = members) to row.membershipIds
        }
        rankMembershipEdits(CategoryBoard.FAVORITES, membershipEdits, access, appendTo)
        undo.forEach { (row, _) ->
            favorites.setFavoriteGroups(row.sourceId, row.comicId, row.categoryMemberships.orEmpty())
        }
        return CategoryUndo(favorites = undo)
    }

    suspend fun undo(edit: CategoryUndo) {
        if (edit.books.isNotEmpty()) write(CategoryBoard.SHELF) { access ->
            ensureCategory(edit.epoch == ContentMutationGate.epoch)
            val original = edit.books.associate { it.first.id to it.second }
            val works = edit.books.filter { it.first.isComic }.associate {
                (it.first.sourceId to it.first.comicId) to it.second
            }
            applyBooks(edit.books.map { it.first }, access) { row ->
                original[row.id] ?: works[row.sourceId to row.comicId] ?: throw CategoryDenied()
            }
        }
        if (edit.favorites.isNotEmpty()) write(CategoryBoard.FAVORITES) { access ->
            ensureCategory(edit.epoch == ContentMutationGate.epoch)
            val before = edit.favorites.associate { (it.first.sourceId to it.first.comicId) to it.second }
            applyFavorites(edit.favorites.map { it.first }, access) { before.getValue(it.sourceId to it.comicId) }
        }
    }

    companion object {
        fun requirePlacement(ids: Set<Int>, directory: List<CategoryEntity>, access: CoverAccess): Set<CategoryEntity> {
            val users = directory.filterTo(linkedSetOf()) { it.id in ids && it.name != DEFAULT_CATEGORY }
            ensureCategory(users.size == ids.size)
            val effective = if (ids.isEmpty()) directory.filter { it.name == DEFAULT_CATEGORY } else users
            ensureCategory((ids.isNotEmpty() || effective.size == 1) && effective.all { group ->
                group.id > 0 && directory.count { it.name == group.name } == 1 &&
                    (!access.privacyEnabled || !group.isProtected || group.id in access.unlockedCategoryIds)
            })
            return users
        }
    }
}
