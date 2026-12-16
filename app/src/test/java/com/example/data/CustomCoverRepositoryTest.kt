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
                               source: String? = "s"): Book {
        val book = Book(id = id, title = "书$id", filePath = "test://$id", category = category,
            contentType = if (comic) "COMIC" else "NOVEL", sourceId = source,
            comicId = source?.let { "w" }, coverUri = "original$id", comicChapterIndex = id)
        dao.insertBook(book)
        return book
    }

    private suspend fun get(id: Int) = checkNotNull(dao.getBookById(id))

    @Test fun localBooksNeverSyncAndNewNamesDoNotOverwriteTheOriginal() = runBlocking {
        val novel = CoverTarget.Shelf(create(1, comic = false))
        val localComic = CoverTarget.Shelf(create(2, source = null))
        assertFalse(covers.inspect(novel)!!.canSync)
        assertFalse(covers.inspect(localComic)!!.canSync)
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
        val path = covers.save(CoverTarget.Shelf(first), jpeg, sync = true)
        assertEquals(path, fav.allFavoritesSync().single().customCoverPath)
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
        val favoritePath = covers.save(CoverTarget.Favorite(favorite), jpeg)
        val undo = covers.reset(first, sync = true)
        assertEquals("original1", get(1).effectiveCoverUri)
        assertEquals("thumb", fav.allFavoritesSync().single().effectiveCoverPath)
        dao.updateProgress(1, 1, 72, false, 99L)
        fav.updateChapterSnapshot("s", "w", favorite.favoritedAt, "latest", "最新话", 1L, 2L)
        assertTrue(covers.undo(undo))
        assertEquals(72, get(1).scrollOffset)
        assertEquals(shelfPath, get(1).customCoverUri)
        assertEquals(shelfPath, get(2).customCoverUri)
        assertEquals(favoritePath, fav.allFavoritesSync().single().customCoverPath)
        assertEquals("latest", fav.allFavoritesSync().single().latestChapterId)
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
        assertFalse(covers.inspect(public)!!.canSync)
        assertTrue(runCatching { covers.save(public, jpeg, sync = true) }.isFailure)
        grants = grants.copy(unlockedCategoryIds = setOf(2), favoritesLocked = false)
        val hidden = covers.save(locked, jpeg)
        grants = grants.copy(unlockedCategoryIds = emptySet(), hiddenBookIds = setOf(1))
        assertNull(covers.inspect(public))
        assertTrue(runCatching { covers.clearAll() }.isFailure)
        assertTrue(runCatching { covers.save(locked, jpeg) }.isFailure)
        assertTrue(runCatching { covers.save(CoverTarget.Favorite(favorite), jpeg, sync = true) }.isFailure)
        grants = grants.copy(hiddenBookIds = emptySet())
        dao.moveBookCategory(1, public.book.filePath, public.book.addedTime, "locked")
        assertTrue(runCatching { covers.save(public, jpeg) }.isFailure)
        assertEquals(listOf(File(hidden)), dir.listFiles().orEmpty().toList())
        assertEquals(hidden, get(2).customCoverUri)
        assertNull(get(3).customCoverUri)
        assertTrue(covers.inspect(CoverTarget.Shelf(create(4, "未分类"))) != null)
    }

    @Test fun staleRowsRollBackBothTablesAndDoNotLeaveTemporaryFiles() = runBlocking {
        val target = CoverTarget.Shelf(create(1))
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER refuse BEFORE UPDATE OF customCoverPath ON favorites
            BEGIN SELECT RAISE(ABORT, 'injected failure'); END""")
        assertTrue(runCatching { covers.save(target, jpeg, sync = true) }.isFailure)
        assertFalse(get(1).hasCustomCover)
        assertFalse(fav.allFavoritesSync().single().hasCustomCover)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        dao.deleteBook(target.book)
        assertTrue(runCatching { covers.save(target, jpeg) }.isFailure)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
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
