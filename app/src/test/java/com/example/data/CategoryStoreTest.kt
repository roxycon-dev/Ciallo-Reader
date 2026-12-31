package com.example.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.favorite.*
import com.example.source.SearchBook
import com.example.ui.shelf.downloadedComicShelfEntries
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CategoryStoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: AppDatabase
    private lateinit var store: CategoryStore
    private val books get() = db.bookDao()
    private val favorites get() = db.favoriteDao()
    private var grant = CoverAccess(true, emptySet(), false)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val shelf = CategoryBoard.SHELF
    private val likes = CategoryBoard.FAVORITES

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        store = CategoryStore(db) { grant }
        runBlocking { BookRepository(app, books, db).ensureDefaultCategory() }
    }

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private suspend fun add(title: String, chapter: String? = null, work: String = "work"): Book {
        val row = Book(title = title, filePath = "fixture:$title", scrollOffset = 55,
            currentChapterIndex = 2, isFinished = true, customCoverUri = "cover:$title",
            contentType = if (chapter == null) "NOVEL" else "COMIC",
            sourceId = if (chapter == null) null else "source",
            comicId = if (chapter == null) null else work, comicChapterId = chapter)
        return books.insertBookWithChapters(row,
            listOf(Chapter(bookId = 0, chapterOrder = 0, title = title, content = "body")))
    }

    private suspend fun read(book: Book) = checkNotNull(books.getBookById(book.id))

    @Test fun revealNewImportPreservesPreferredAndAlreadyVisibleSecondaryTab() = runBlocking {
        val first = store.create(shelf, "A")
        val second = store.create(shelf, "B")
        val coordinator = com.example.CategoryCoordinator(scope, db, { grant }) { fail(it) }
        val row = add("selected")
        store.editBooks(listOf(row), MembershipDelta(setOf(first.id, second.id)))
        store.changePrefs(shelf) { it.copy(preferredId = second.id, showTabs = false) }
        coordinator.revealImport(read(row)).join()
        assertEquals(CategoryPreferences("SHELF", second.id, first.id, showTabs = false), store.prefs(shelf))
        store.changePrefs(shelf) { it.copy(activeId = second.id) }
        coordinator.revealImport(read(row)).join()
        assertEquals(second.id, store.prefs(shelf).activeId)
    }

    private suspend fun denied(block: suspend () -> Unit) {
        try { block(); fail("missing category or lock was silently ignored") }
        catch (_: CategoryDenied) {}
    }

    @Test fun moveUsesBoardIndicesAndRejectsStaleOrOutOfBoundsDrops() = runBlocking {
        val items = (1..4).map { store.create(shelf, "组$it") }
        val peers = (1..4).map { store.create(likes, "组$it") }
        val before = store.groups(shelf)
        val system = before.first()
        assertTrue(system.system)
        store.move(shelf, items[0], 4)
        val moved = store.groups(shelf)
        assertEquals(listOf(system.id, items[1].id, items[2].id, items[3].id, items[0].id), moved.map { it.id })
        assertEquals(peers, store.groups(likes).filterNot { it.system })
        denied { store.move(shelf, items[0], 2, before.map { it.id }) }
        denied { store.move(shelf, items[0], -1) }
        denied { store.move(shelf, items[0], 0) }
        denied { store.move(shelf, items[0], 5) }
        denied { store.move(shelf, system, 1) }
        assertEquals(moved, store.groups(shelf))
        store.move(shelf, items[0], 1)
        store.move(likes, peers[3], store.groups(likes).indexOf(peers[0]))
        assertEquals(before, store.groups(shelf))
        assertEquals(peers[3].id, store.groups(likes).first { !it.system }.id)
    }

    @Test fun moveChecksEveryCrossedLockAndRollsBackIfTheGrantChangesAfterWrite() = runBlocking {
        val rows = (1..5).map { store.create(shelf, "分类$it") }
        books.setCategoryProtected(rows[2].id, true)
        val before = store.groups(shelf)
        denied { store.move(shelf, rows[0], 5) }
        denied { store.move(shelf, rows[4], 1) }
        denied { store.move(shelf, rows[2], 2) }
        denied { store.move(shelf, rows[3], 3) }
        assertEquals(before, store.groups(shelf))
        var first = true
        val relocking = CategoryStore(db) {
            if (first) grant.copy(unlockedCategoryIds = setOf(rows[2].id)).also { first = false } else grant
        }
        denied { relocking.move(shelf, rows[0], 5) }
        assertEquals(before, store.groups(shelf))
        store.move(shelf, rows[0], 2)
        assertEquals(before[3], store.groups(shelf)[3])
    }

    @Test fun manualBlockUsesDisplayOrderAndRanksSurviveSortsAndMembershipChanges() = runBlocking {
        val parent = store.create(shelf, "手排")
        val second = store.create(shelf, "其他")
        val f = store.create(likes, "手排")
        val a = add("a")
        val b = add("b")
        val c = add("c")
        val d = add("d")
        val e = add("e")
        store.editBooks(listOf(a,b,c,d), MembershipDelta(setOf(parent.id)))
        store.editBooks(listOf(e), MembershipDelta(setOf(second.id)))
        store.sort(shelf, parent, SHELF_MANUAL, false)
        val before = listOf(a,b,c,d).map { it.orderKey() }
        val epoch = ContentMutationGate.epoch
        store.reorderWorks(shelf, parent, before, setOf(c.orderKey(), a.orderKey()), WorkInsertion(d.orderKey(), true), grant, epoch)
        fun expected(book: Book) = book.orderKey()
        assertEquals(listOf(b,d,a,c).map(::expected), books.categoryWorkRanks(shelf.name, parent.id).map { it.workKey })
        assertTrue(books.categoryWorkRanks(shelf.name, second.id).isEmpty())
        assertTrue(books.categoryWorkRanks(likes.name, f.id).isEmpty())
        denied { store.reorderWorks(shelf, parent, before, setOf(b.orderKey()), WorkInsertion(d.orderKey(), true), grant, epoch) }
        store.sort(shelf, parent, "1", false)
        denied { store.reorderWorks(shelf, parent, listOf(b,d,a,c).map(::expected), setOf(b.orderKey()), WorkInsertion(d.orderKey(), true), grant, epoch) }
        store.editBooks(listOf(read(e)), MembershipDelta(setOf(parent.id)))
        val known = read(a)
        val new = books.insertBookWithChapters(Book(title = "new", filePath = "new", categoryMemberships = known.categoryMemberships),
            emptyList())
        store.sort(shelf, parent, SHELF_MANUAL, false)
        assertEquals(listOf(b,d,a,c,e,new).map(::expected), books.categoryWorkRanks(shelf.name, parent.id).map { it.workKey })
        store.removeBooksFromGroup(parent, listOf(read(e), read(a)))
        assertEquals(setOf(second.name), read(e).memberNames)
        assertEquals(setOf(DEFAULT_CATEGORY), read(a).memberNames)
        assertEquals(55, read(a).scrollOffset)
        assertEquals("body", books.getChaptersListForBook(a.id).single().content)
        denied { store.removeBooksFromGroup(store.groups(shelf).first(), listOf(read(a))) }
        assertEquals(listOf(b,d,c,new).map(::expected), books.categoryWorkRanks(shelf.name, parent.id).map { it.workKey })
    }

    @Test fun bothFavoriteAndShelfOrdersHideLockedSecondaryWorksAndRollbackOnRelock() = runBlocking {
        val public = store.create(shelf, "公开")
        val private = store.create(shelf, "保护")
        val fav = store.create(likes, "公开")
        val more = store.create(likes, "另一组")
        val a = add("a", "1", "w")
        val a2 = add("a2", "2", "w")
        val b = add("b")
        val c = add("c")
        store.editBooks(listOf(a,a2), MembershipDelta(setOf(public.id, private.id)))
        store.editBooks(listOf(b,c), MembershipDelta(setOf(public.id)))
        val repo = FavoriteRepository(favorites, { null }, scope).also { it.categoryStore = store }
        repo.add(SearchBook("w", "source", "protected", "fixture"), firstGroups = setOf(fav.id))
        repo.add(SearchBook("v", "source", "other", "fixture"), firstGroups = setOf(fav.id, more.id))
        repo.add(SearchBook("u", "source", "third", "fixture"), firstGroups = setOf(fav.id))
        val remote = favorites.allFavoritesSync().associateBy { it.comicId }
        store.sort(shelf, public, SHELF_MANUAL, false)
        store.sort(likes, fav, FAVORITES_MANUAL, false)
        books.setCategoryProtected(private.id, true)
        val epoch = ContentMutationGate.epoch
        val shelfBefore = listOf(b,c).map { it.orderKey() }
        store.reorderWorks(shelf, public, shelfBefore, setOf(c.orderKey()), WorkInsertion(b.orderKey(), false), grant, epoch)
        assertEquals(listOf(a,c,b).map { it.orderKey() }, books.categoryWorkRanks(shelf.name, public.id).map { it.workKey })
        denied { store.removeBooksFromGroup(public, listOf(read(b), read(a))) }
        assertTrue(read(b).inCategory(public.name))
        val visibleFavs = remote.values.filter { it.comicId != "w" }.sortedWith(favoriteLegacyOrder)
        val oldAccess = grant
        var next = true
        val relocking = CategoryStore(db) {
            if (next) oldAccess.also { next = false } else oldAccess.copy(favoritesLocked = true)
        }
        denied { relocking.reorderWorks(likes, fav, visibleFavs.map { it.orderKey() },
            setOf(visibleFavs.last().orderKey()), WorkInsertion(visibleFavs.first().orderKey(), false), oldAccess, epoch) }
        assertTrue(books.categoryWorkRanks(likes.name, fav.id).isEmpty())
        store.reorderWorks(likes, fav, visibleFavs.map { it.orderKey() }, setOf(visibleFavs.last().orderKey()),
            WorkInsertion(visibleFavs.first().orderKey(), false), grant, epoch)
        assertEquals(visibleFavs.reversed().map { it.orderKey() },
            books.categoryWorkRanks(likes.name, fav.id).map { it.workKey }.filterNot { it == remote.getValue("w").orderKey() })
        store.removeFavoritesFromGroup(fav, listOf(favorites.favorite("source", "v")!!, favorites.favorite("source", "u")!!))
        assertEquals(setOf(more.name), favorites.favorite("source", "v")!!.memberNames)
        assertEquals(setOf(DEFAULT_CATEGORY), favorites.favorite("source", "u")!!.memberNames)
        assertTrue(books.categoryWorkRanks(likes.name, more.id).isEmpty())
        grant = grant.copy(unlockedCategoryIds = setOf(private.id))
        store.removeBooksFromGroup(public, listOf(read(a)))
        assertEquals(setOf(private.name), read(a).memberNames)
        assertEquals(read(a).memberNames, read(a2).memberNames)
    }

    @Test fun labelDropSeedsTargetBeforeAppendingDispersedOlderWorks() = runBlocking {
        val source = store.create(shelf, "来源")
        val target = store.create(shelf, "目标")
        val a = add("较早作品A")
        val b = add("较早作品B")
        val last = add("目标原作")
        store.editBooks(listOf(a,b,last), MembershipDelta(setOf(source.id)))
        store.editBooks(listOf(read(last)), MembershipDelta(setOf(target.id)))
        store.editBooks(listOf(read(b), read(a)), MembershipDelta(setOf(target.id)), appendTo = target.id)
        val ordered = books.categoryWorkRanks(shelf.name, target.id)
        assertEquals(listOf(last,b,a).map { it.orderKey() }, ordered.map { it.workKey })
        assertEquals(setOf(source.name, target.name), read(a).memberNames)
        assertTrue(books.categoryWorkRanks(shelf.name, source.id).isEmpty())
        store.sort(shelf, target, SHELF_MANUAL, false)
        assertEquals(ordered, books.categoryWorkRanks(shelf.name, target.id))
    }

    @Test fun triStateOnlyAppliesRealDeltasAndRestoresIndividualSets() = runBlocking {
        val a = store.create(shelf, "医学").id
        val b = store.create(shelf, "阅读,::日常").id
        val c = store.create(shelf, "学习").id
        val x = add("甲")
        val y = add("乙")
        store.editBooks(listOf(x), MembershipDelta(setOf(a, b)))
        store.editBooks(listOf(y), MembershipDelta(setOf(a)))
        val rows = listOf(read(x), read(y))
        val state = categoryChecks(listOf(a, b, c), rows.map { it.membershipIds })
        assertEquals(mapOf(a to CategoryCheck.ALL, b to CategoryCheck.MIXED, c to CategoryCheck.NONE), state)
        val mixed = state.getValue(b)
        assertEquals(CategoryCheck.NONE, mixed.next(mixed))
        assertEquals(CategoryCheck.ALL, mixed.next(mixed).next(mixed))
        assertEquals(mixed, mixed.next(mixed).next(mixed).next(mixed))
        val change = membershipDelta(state, mapOf(a to CategoryCheck.NONE, c to CategoryCheck.ALL))
        val undo = store.editBooks(rows, change)
        assertEquals(setOf(b, c), read(x).membershipIds)
        assertEquals(setOf(c), read(y).membershipIds)
        assertEquals(2, books.getBooksCount())
        assertEquals(55, read(x).scrollOffset)
        assertEquals("cover:甲", read(x).customCoverUri)
        assertEquals("body", books.getChaptersListForBook(x.id).single().content)
        books.updateProgress(x.id, 3, 67, false, 123)
        store.undo(undo)
        assertEquals(setOf(a, b), read(x).membershipIds)
        assertEquals(setOf(a), read(y).membershipIds)
        assertEquals(67, read(x).scrollOffset)
        denied { store.undo(undo) }
    }

    @Test fun independentBoardsRetainOtherMembershipsOnRenameDeleteAndRefresh() = runBlocking {
        val a = store.create(shelf, "同名")
        val b = store.create(shelf, "本地")
        val c = store.create(likes, "同名")
        val d = store.create(likes, "在线")
        val book = add("本地书")
        store.editBooks(listOf(book), MembershipDelta(setOf(a.id,b.id)))
        val repo = FavoriteRepository(favorites, { null }, scope).also { it.categoryStore = store }
        val entry = SearchBook("id", "s", "收藏书", "作者")
        repo.add(entry, firstGroups = setOf(c.id,d.id))
        favorites.setCustomCover("s", "id", "cover:favorite")
        favorites.upsertProgress(ComicProgressEntity("s", "id", lastChapterId = "42"))
        val added = checkNotNull(favorites.favorite("s", "id")).favoritedAt
        repo.add(entry.copy(title = "刷新书名"), firstGroups = emptySet())
        val refreshed = checkNotNull(favorites.favorite("s", "id"))
        assertEquals(setOf(c.id,d.id), refreshed.membershipIds)
        assertEquals("刷新书名", refreshed.title)
        assertEquals(added, refreshed.favoritedAt)
        assertEquals("cover:favorite", refreshed.customCoverPath)
        store.changePrefs(shelf) { it.copy(preferredId = a.id, activeId = a.id, showCounts = false) }
        store.changePrefs(likes) { it.copy(preferredId = c.id, activeId = c.id, showTabs = false) }
        store.rename(shelf, a, "改名")
        store.reorder(likes, d, -1)
        store.sort(likes, c, "TITLE", true)
        assertEquals(setOf("改名", "本地"), read(book).memberNames)
        assertEquals(listOf("在线","同名"), store.groups(likes).filterNot { it.system }.map { it.name })
        assertTrue(store.groups(likes).last().descending)
        assertEquals(a.id, store.prefs(shelf).preferredId)
        store.delete(likes, c)
        assertEquals(setOf("在线"), favorites.allFavoritesSync().single().memberNames)
        assertEquals(-1, store.prefs(likes).preferredId)
        assertEquals(0, store.prefs(likes).activeId)
        assertEquals(a.id, store.prefs(shelf).activeId)
        assertFalse(store.prefs(likes).showTabs)
        assertTrue(store.prefs(shelf).showTabs)
        store.delete(shelf, store.groups(shelf).single { it.id == a.id })
        assertEquals(setOf("本地"), read(book).memberNames)
        store.delete(shelf, b)
        store.delete(likes, d)
        assertEquals(setOf(DEFAULT_CATEGORY), read(book).memberNames)
        assertEquals(setOf(DEFAULT_CATEGORY), favorites.allFavoritesSync().single().memberNames)
        assertEquals("42", favorites.progress("s", "id")?.lastChapterId)
        assertEquals(1, books.getBooksCount())
        denied { store.delete(likes, store.groups(likes).first()) }
        denied { store.create(shelf, "全部") }
    }

    @Test fun anyLockedMembershipCancelsTheEntireBatchAndProtectsRemovalAndUndo() = runBlocking {
        val public = store.create(shelf, "公开")
        val hidden = store.create(shelf, "加密")
        val x = add("甲")
        val y = add("乙")
        val edit = store.editBooks(listOf(x), MembershipDelta(setOf(public.id, hidden.id)))
        books.setCategoryProtected(hidden.id, true)
        denied { store.editBooks(listOf(y,read(x)), MembershipDelta(remove = setOf(hidden.id))) }
        denied { store.editBooks(listOf(y), MembershipDelta(add = setOf(hidden.id))) }
        denied { store.delete(shelf, public) }
        denied { store.rename(shelf, public, "更名") }
        denied { store.undo(edit) }
        assertTrue(read(y).membershipIds.isEmpty())
        assertEquals(setOf(public.id,hidden.id), read(x).membershipIds)
        grant = grant.copy(unlockedCategoryIds = setOf(hidden.id))
        denied { store.delete(shelf, hidden) }
        store.editBooks(listOf(read(x)), MembershipDelta(remove = setOf(hidden.id)))
        assertEquals(setOf(public.id), read(x).membershipIds)
        val current = grant
        var calls = 0
        val relock = CategoryStore(db) { if (++calls == 1) current else current.copy(unlockedCategoryIds = emptySet()) }
        denied { relock.editBooks(listOf(read(x), read(y)), MembershipDelta(add = setOf(hidden.id))) }
        assertEquals(setOf(public.id), read(x).membershipIds)
        assertTrue(read(y).membershipIds.isEmpty())
        grant = grant.copy(favoritesLocked = true)
        denied { store.create(likes, "锁中") }
    }

    @Test fun lockedMembershipCannotBeBypassedByReorderingOrEditingTheLinkedFavoriteGroup() = runBlocking {
        val open = store.create(shelf, "公开")
        val locked = store.create(shelf, "隐私")
        val liked = store.create(likes, "独立")
        val local = add("作品", "1")
        val online = FavoriteEntity("source", "work", "作品")
        favorites.insertFavorite(online)
        store.editFavorites(listOf(online), MembershipDelta(setOf(liked.id)))
        store.editBooks(listOf(local), MembershipDelta(setOf(open.id, locked.id)))
        books.setCategoryProtected(locked.id, true)
        denied { store.reorder(shelf, open, 1) }
        denied { store.rename(likes, liked, "修改") }
        denied { store.delete(likes, liked) }
        assertEquals(setOf("独立"), favorites.allFavoritesSync().single().memberNames)
        grant = grant.copy(unlockedCategoryIds = setOf(locked.id))
        store.rename(likes, liked, "成功")
        assertEquals(setOf("成功"), favorites.allFavoritesSync().single().memberNames)
        assertEquals(setOf("公开", "隐私"), read(local).memberNames)
    }

    @Test fun mangaEditAndNewChaptersUseWorkKeyAndNeverBorrowFromFavoritesOrOtherSources() = runBlocking {
        val shelfA = store.create(shelf, "A")
        val shelfB = store.create(shelf, "B")
        val fav = store.create(likes, "Favorite")
        val first = add("漫画一", "1")
        val second = add("漫画二", "2")
        val other = add("漫画三", "3", "other")
        val favorite = FavoriteEntity("source","work","favorite", customCoverPath = "favorite private")
        favorites.insertFavorite(favorite)
        store.editFavorites(listOf(favorite), MembershipDelta(add = setOf(fav.id)))
        store.editBooks(listOf(second), MembershipDelta(setOf(shelfA.id, shelfB.id)))
        val candidate = first.copy(id = 0, filePath = "fixture:next", customCoverUri = null, comicChapterId = "4")
        val next = books.insertDownloadedChapter(app, candidate, emptyList())
        for (row in listOf(first, second, next)) assertEquals(setOf("A", "B"), read(row).memberNames)
        assertTrue(read(other).membershipIds.isEmpty())
        assertEquals(setOf("Favorite"), favorites.allFavoritesSync().single().memberNames)
        assertEquals(2, downloadedComicShelfEntries(books.getAllBooksSync()).size)
        assertEquals(3, books.downloadedComicChapters("source", "work").size)
        assertNull(read(next).customCoverUri)
        store.editBooks(listOf(read(next)), MembershipDelta(remove = setOf(shelfA.id,shelfB.id)))
        assertTrue(books.downloadedComicChapters("source", "work").all { it.membershipIds.isEmpty() })
    }

    @Test fun firstPlacementCannotBeReboundByNameAndFavoriteSourceChangeUnionsBothSets() = runBlocking {
        assertEquals(emptySet<Int>(), firstPlacement(-1, emptySet()))
        assertNull(firstPlacement(-1, setOf(1, 2)))
        assertNull(firstPlacement(5, setOf(1, 2)))
        assertEquals(setOf(2), firstPlacement(2, setOf(1, 2)))
        assertEquals(emptySet<Int>(), firstPlacement(0, setOf(1, 2)))
        val first = store.create(likes, "原有")
        val second = store.create(likes, "目标")
        val one = FavoriteEntity("source1", "a", "旧")
        val two = FavoriteEntity("source2", "b", "新")
        favorites.insertFavorite(one)
        favorites.insertFavorite(two)
        store.editFavorites(listOf(one), MembershipDelta(setOf(first.id)))
        store.editFavorites(listOf(two), MembershipDelta(setOf(second.id)))
        favorites.migrateKey("source1","a","source2","b")
        assertEquals(setOf("原有","目标"),favorites.allFavorites().first().single().memberNames)
        val snapshot = favorites.allFavoritesSync().single()
        store.delete(likes, first)
        val fresh = store.create(likes, first.name)
        assertNotEquals(first.id, fresh.id)
        denied { store.editFavorites(listOf(snapshot), MembershipDelta(setOf(fresh.id))) }
    }
}
