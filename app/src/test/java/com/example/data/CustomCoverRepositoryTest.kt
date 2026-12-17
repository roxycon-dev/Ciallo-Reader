package com.example.data

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.favorite.FavoriteEntity
import com.example.data.favorite.FavoriteRepository
import com.example.library.ComicLocalImporter
import com.example.source.ComicChapter
import com.example.source.SearchBook
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CustomCoverRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = context.filesDir
    private val dir = File(root, "custom_covers")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: AppDatabase
    private val dao get() = db.bookDao()
    private val fav get() = db.favoriteDao()
    private lateinit var covers: CustomCoverRepository
    private var grants = CoverAccess(true, emptySet(), false)
    private val favorite = FavoriteEntity("s", "w", "收藏", coverUrl = "remote", localThumbPath = "thumb")
    private val jpeg by lazy {
        val bitmap = Bitmap.createBitmap(720, 1008, Bitmap.Config.ARGB_8888)
        ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
            bitmap.recycle()
            it.toByteArray()
        }
    }

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        covers = CustomCoverRepository(context, db) { grants }
        dao.insertCategory(CategoryEntity(1, DEFAULT_CATEGORY))
        dao.insertCategory(CategoryEntity(2, "locked", isProtected = true))
        fav.insertFavorite(favorite)
    }

    @After fun teardown() = runBlocking {
        scope.coroutineContext[Job]!!.cancelAndJoin()
        db.close()
    }

    private suspend fun create(id: Int, category: String = DEFAULT_CATEGORY, comic: Boolean = true,
                               source: String? = "s", work: String = "w"): Book {
        val book = Book(id = id, title = "书$id", filePath = "test://$id", category = category,
            contentType = if (comic) "COMIC" else "NOVEL", sourceId = source,
            comicId = source?.let { work }, coverUri = "original$id", comicChapterIndex = id)
        dao.insertBook(book)
        return book
    }

    private suspend fun get(id: Int) = checkNotNull(dao.getBookById(id))

    @Test fun secondaryLockSeparatesGroupsAndRevokesAStaleResetWithoutChangingThePrimary() = runBlocking {
        val open = CategoryEntity(3, "public")
        val secondary = CategoryEntity(4, "secondary", true)
        dao.insertCategory(open)
        dao.insertCategory(secondary)
        create(1, open.name)
        create(2, open.name)
        dao.setBookGroups(listOf(2), setOf(open, secondary))
        val public = CoverTarget.Shelf(get(1))
        val locked = CoverTarget.Shelf(get(2))
        assertEquals(public.book.category, locked.book.category)
        assertNull(covers.inspect(locked))
        assertEquals(listOf(1), covers.inspect(public)!!.chapters.map { it.id })
        covers.save(public, jpeg)
        assertNull(get(2).customCoverUri)
        val undo = covers.reset(public)
        dao.setBookGroups(listOf(1), setOf(open, secondary))
        assertFalse(covers.undo(undo))
        grants = grants.copy(unlockedCategoryIds = setOf(secondary.id))
        assertFalse(covers.undo(undo))
        assertNull(covers.inspect(public))
        assertEquals(setOf(1, 2), covers.inspect(locked)!!.chapters.map { it.id }.toSet())
        val updated = covers.save(locked, jpeg)
        assertEquals(updated, get(1).customCoverUri)
        grants = grants.copy(unlockedCategoryIds = emptySet())
        assertTrue(runCatching { covers.reset(locked) }.isFailure)
        assertTrue(runCatching { covers.clearAll() }.isFailure)
    }

    @Test fun localCoversEditOnlyTheSelectedBookAndNeverOverwriteTheOriginal() = runBlocking {
        val novel = CoverTarget.Shelf(create(1, comic = false))
        val localComic = CoverTarget.Shelf(create(2, source = null))
        assertTrue(covers.inspect(novel)!!.chapters.isEmpty())
        assertEquals(listOf(2), covers.inspect(localComic)!!.chapters.map { it.id })
        val first = covers.save(novel, jpeg)
        val next = covers.save(novel, jpeg)
        assertNotEquals(first, next)
        assertArrayEquals(jpeg, File(next).readBytes())
        assertEquals(next, get(1).effectiveCoverUri)
        assertEquals("original1", get(1).coverUri)
        assertFalse(get(2).hasCustomCover)
        assertFalse(fav.allFavoritesSync().single().hasCustomCover)
        val local = covers.save(localComic, jpeg)
        assertTrue(File(local).delete())
        val refreshed = covers.inspect(localComic)!!.target as CoverTarget.Shelf
        assertEquals("original2", refreshed.book.effectiveCoverUri)
        assertEquals(next, get(1).customCoverUri)
    }

    @Test fun downloadInheritsWithinOneCategoryAndDeletionChecksBothTables() = runBlocking {
        val first = create(1)
        create(2, "locked")
        val path = covers.save(CoverTarget.Shelf(first), jpeg)
        assertNull(fav.allFavoritesSync().single().customCoverPath)
        // Simulate a v1.7.7 shared path still present after updating the app.
        assertEquals(1, fav.setCustomCover("s", "w", path))
        assertNull(get(2).customCoverUri)
        val page = File(context.cacheDir, "page.jpg").apply { writeBytes(jpeg) }
        val downloaded = ComicLocalImporter.importChapter(context, dao,
            SearchBook("w", "s", "漫画", "作者"), ComicChapter("next", "第二话"),
            listOf(page.toURI().toString()), onProgress = {}).getOrThrow()
        assertEquals(path, downloaded.customCoverUri)
        assertNotEquals(path, downloaded.coverUri)
        val library = BookRepository(context, dao, db)
        assertEquals(0L, library.booksDiskBytes(listOf(get(1))))
        library.deleteBook(first) // stale UI row: customCoverUri was still null
        assertTrue(File(path).isFile)
        library.deleteBook(downloaded)
        assertTrue(File(path).isFile)
        FavoriteRepository(fav, { null }, scope).apply { catalogContext = context }.remove("s", "w")
        assertFalse(File(path).exists())
    }

    @Test fun resetAndUndoRestoreEachPriorPathWithoutRevertingProgressOrMetadata() = runBlocking {
        val first = CoverTarget.Shelf(create(1))
        create(2)
        val shelfPath = covers.save(first, jpeg)
        assertEquals(shelfPath, get(2).customCoverUri)
        assertNull(fav.allFavoritesSync().single().customCoverPath)
        val favoriteTarget = CoverTarget.Favorite(favorite)
        val favoritePath = covers.save(favoriteTarget, jpeg)
        assertNotEquals(shelfPath, favoritePath)
        val differingPath = File(dir, "book_2_01234567.jpg").apply { writeBytes(jpeg) }.path
        assertEquals(1, dao.setCustomCovers(listOf(2), differingPath))
        val shelfUndo = covers.reset(first)
        assertEquals("original1", get(1).effectiveCoverUri)
        assertEquals("original2", get(2).effectiveCoverUri)
        assertEquals(favoritePath, fav.allFavoritesSync().single().effectiveCoverPath)
        dao.updateProgress(1, 1, 72, false, 99L)
        assertTrue(covers.undo(shelfUndo))
        assertEquals(72, get(1).scrollOffset)
        assertEquals(shelfPath, get(1).customCoverUri)
        assertEquals(differingPath, get(2).customCoverUri)

        val favoriteUndo = covers.reset(favoriteTarget)
        assertEquals("thumb", fav.allFavoritesSync().single().effectiveCoverPath)
        fav.updateChapterSnapshot("s", "w", favorite.favoritedAt, "latest", "fixture", 1L, 2L)
        assertTrue(covers.undo(favoriteUndo))
        assertEquals(favoritePath, fav.allFavoritesSync().single().customCoverPath)
        assertEquals("latest", fav.allFavoritesSync().single().latestChapterId)
        assertEquals(shelfPath, get(1).customCoverUri)
        assertEquals(differingPath, get(2).customCoverUri)
        val stale = covers.reset(first)
        val newer = covers.save(first, jpeg)
        assertFalse(covers.undo(stale))
        assertEquals(newer, get(1).effectiveCoverUri)
    }

    @Test fun lockRelockPendingDeletionUnknownAndMovedTargetsAreRecheckedBeforeCommit() = runBlocking {
        val public = CoverTarget.Shelf(create(1))
        val locked = CoverTarget.Shelf(create(2, "locked"))
        create(3, "orphan")
        grants = grants.copy(favoritesLocked = true)
        assertEquals(listOf(1), covers.resolveOnline("s", "w").filterIsInstance<CoverTarget.Shelf>().map { it.book.id })
        assertNull(covers.inspect(locked))
        assertEquals(listOf(1), covers.inspect(public)!!.chapters.map { it.id })
        assertNull(covers.inspect(CoverTarget.Favorite(favorite)))
        assertTrue(runCatching { covers.save(CoverTarget.Favorite(favorite), jpeg) }.isFailure)
        grants = grants.copy(unlockedCategoryIds = setOf(2), favoritesLocked = false)
        val hidden = covers.save(locked, jpeg)
        grants = grants.copy(unlockedCategoryIds = emptySet(), hiddenBookIds = setOf(1), favoritesLocked = true)
        assertNull(covers.inspect(public))
        assertTrue(runCatching { covers.clearAll() }.isFailure)
        assertTrue(runCatching { covers.save(locked, jpeg) }.isFailure)
        grants = grants.copy(hiddenBookIds = emptySet())
        dao.moveBookCategory(1, public.book.filePath, public.book.addedTime, "locked")
        assertTrue(runCatching { covers.save(public, jpeg) }.isFailure)
        assertEquals(listOf(File(hidden)), dir.listFiles().orEmpty().toList())
        assertEquals(hidden, get(2).customCoverUri)
        assertNull(get(3).customCoverUri)
        assertTrue(covers.inspect(CoverTarget.Shelf(create(4, "未分类"))) != null)
    }

    @Test fun favoriteCanUseOnlyCurrentAuthorizedWorksAndWritesOnlyItsOwnRow() = runBlocking {
        val first = create(1)
        val locked = create(2, "locked")
        val pending = create(3)
        val orphan = create(4, "orphan")
        val wrongSource = create(5, source = "other")
        val wrongWork = create(6, work = "other")
        val downloadedNovel = create(7, comic = false)
        dao.insertCategory(CategoryEntity(3, "visible"))
        val secondCategory = create(8, "visible")
        val target = CoverTarget.Favorite(favorite)
        grants = grants.copy(hiddenBookIds = setOf(pending.id))
        assertEquals(setOf(first.id, secondCategory.id, downloadedNovel.id),
            covers.inspect(target)!!.chapters.map { it.id }.toSet())
        assertEquals(listOf(first.id), covers.inspect(CoverTarget.Shelf(first))!!.chapters.map { it.id })
        val selected = covers.save(target, jpeg, sourceBook = downloadedNovel)
        assertEquals(selected, fav.allFavoritesSync().single().customCoverPath)
        for (invalid in listOf(locked, pending, orphan, wrongSource, wrongWork,
            first.copy(filePath = first.filePath + "/stale"))) {
            assertTrue("Invalid source ${invalid.id} must be rejected",
                runCatching { covers.save(target, jpeg, sourceBook = invalid) }.isFailure)
        }
        grants = grants.copy(unlockedCategoryIds = setOf(2))
        assertTrue(covers.inspect(target)!!.chapters.any { it.id == locked.id })
        val accessReads = AtomicInteger()
        val relocking = CustomCoverRepository(context, db) {
            if (accessReads.incrementAndGet() == 1) grants else grants.copy(unlockedCategoryIds = emptySet())
        }
        assertTrue(runCatching { relocking.save(target, jpeg, sourceBook = locked) }.isFailure)
        assertEquals(selected, fav.allFavoritesSync().single().customCoverPath)
        assertEquals(setOf(File(selected)), dir.listFiles().orEmpty().toSet())
        assertTrue(dao.getAllBooksSync().none { it.hasCustomCover })
    }

    @Test fun updatesNeverTouchTheOtherTableAndFailedWritesLeakNoFiles() = runBlocking {
        val target = CoverTarget.Shelf(create(1))
        create(2)
        val favoriteTarget = CoverTarget.Favorite(favorite)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER refuse_favorite BEFORE UPDATE OF customCoverPath ON favorites
            BEGIN SELECT RAISE(ABORT, 'injected failure'); END""")
        val shelfPath = covers.save(target, jpeg)
        assertTrue(runCatching { covers.save(favoriteTarget, jpeg) }.isFailure)
        assertNull(fav.allFavoritesSync().single().customCoverPath)
        sql.execSQL("DROP TRIGGER refuse_favorite")
        sql.execSQL("""CREATE TRIGGER refuse_shelf BEFORE UPDATE OF customCoverUri ON books WHEN OLD.id = 2
            BEGIN SELECT RAISE(ABORT, 'injected failure'); END""")
        val favoritePath = covers.save(favoriteTarget, jpeg)
        assertTrue(runCatching { covers.save(target, jpeg) }.isFailure)
        assertEquals(shelfPath, get(1).customCoverUri)
        assertEquals(shelfPath, get(2).customCoverUri)
        assertEquals(favoritePath, fav.allFavoritesSync().single().customCoverPath)
        dao.deleteBook(target.book)
        assertTrue(runCatching { covers.save(target, jpeg) }.isFailure)
        assertEquals(setOf(File(shelfPath), File(favoritePath)), dir.listFiles().orEmpty().toSet())
    }

    @Test fun orphanSweepHonorsAgeLiveRowsLeasesAndPrivateDirectory() = runBlocking {
        val target = CoverTarget.Shelf(create(1))
        val keep = File(covers.save(target, jpeg))
        val leased = File(covers.save(CoverTarget.Favorite(favorite), jpeg))
        val undo = covers.reset(CoverTarget.Favorite(favorite))
        val young = File(dir, "book_1_01234567.jpg").apply { writeBytes(jpeg) }
        val orphan = File(dir, "book_1_01234568.jpg").apply { writeBytes(jpeg) }
        val outside = File(root, orphan.name).apply { writeBytes(jpeg) }
        val old = System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000
        listOf(keep, leased, orphan).forEach { check(it.setLastModified(old)) }
        BookRepository(context, dao, db).cleanupOrphanFiles()
        assertTrue(keep.exists() && leased.exists() && young.exists())
        assertFalse(orphan.exists())
        assertNull(customCoverFile(root, outside.path))
        assertTrue(covers.undo(undo))
        covers.clearAll()
        assertFalse(get(1).hasCustomCover)
        assertFalse(fav.allFavoritesSync().single().hasCustomCover)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(outside.isFile)
    }
}
