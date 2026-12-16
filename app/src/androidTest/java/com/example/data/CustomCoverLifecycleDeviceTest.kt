package com.example.data

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.favorite.FavoriteEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CustomCoverLifecycleDeviceTest {
    @Test fun relockBlocksWritesAndOnlyExpiredUnreferencedFilesAreRetired() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val root = File(app.cacheDir, "cover-lifecycle-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val context = object : ContextWrapper(app) { override fun getFilesDir() = root }
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.bookDao()
            dao.insertCategory(CategoryEntity(1, DEFAULT_CATEGORY))
            dao.insertCategory(CategoryEntity(2, "private", isProtected = true))
            val book = Book(id = 1, title = "sample", filePath = "sample://first", contentType = "COMIC",
                sourceId = "fixture", comicId = "work", coverUri = "original")
            val other = book.copy(id = 2, category = "private", filePath = "sample://second")
            dao.insertBook(book)
            dao.insertBook(other)
            val fav = FavoriteEntity("fixture", "work", "favorite", coverUrl = "original")
            db.favoriteDao().insertFavorite(fav)
            val target = CoverTarget.Favorite(fav)
            var access = CoverAccess(true, emptySet(), false)
            val repo = CustomCoverRepository(context, db) { access }
            val jpeg = ByteArrayOutputStream().use { out ->
                val image = Bitmap.createBitmap(720, 1008, Bitmap.Config.ARGB_8888)
                try { check(image.compress(Bitmap.CompressFormat.JPEG, 90, out)) }
                finally { image.recycle() }
                out.toByteArray()
            }
            // A shared path from v1.7.7 must survive when the other board replaces it.
            val legacy = File(repo.save(CoverTarget.Shelf(book), jpeg))
            assertEquals(1, db.favoriteDao().setCustomCover(fav.sourceId, fav.comicId, legacy.path))
            assertEquals(listOf(book.id), repo.inspect(target)!!.chapters.map { it.id })
            assertTrue(runCatching { repo.save(target, jpeg, sourceBook = other) }.isFailure)
            val removed = File(repo.save(target, jpeg, sourceBook = book))
            assertEquals(legacy.path, dao.getBookById(book.id)?.customCoverUri)
            assertNull(dao.getBookById(other.id)?.customCoverUri)
            val expired = repo.reset(target)
            assertTrue(removed.isFile)
            access = access.copy(unlockedCategoryIds = setOf(2))
            val kept = File(repo.save(target, jpeg, sourceBook = other))
            assertNull(dao.getBookById(other.id)?.customCoverUri)
            access = access.copy(unlockedCategoryIds = emptySet())
            assertTrue(runCatching { repo.save(target, jpeg, sourceBook = other) }.isFailure)
            val undo = repo.reset(target)
            access = access.copy(favoritesLocked = true)
            assertFalse(repo.undo(undo))
            assertTrue(runCatching { repo.save(target, jpeg) }.isFailure)
            access = access.copy(favoritesLocked = false)
            assertTrue(repo.undo(undo))
            delay(5_150)
            withTimeout(4_000) { while (removed.exists()) delay(50) }
            assertFalse(repo.undo(expired))
            assertArrayEquals(jpeg, kept.readBytes())
            assertArrayEquals(jpeg, legacy.readBytes())
            assertEquals(kept.path, db.favoriteDao().allFavoritesSync().single().effectiveCoverPath)
            assertEquals(legacy.path, dao.getBookById(book.id)?.effectiveCoverUri)
            assertEquals("original", dao.getBookById(other.id)?.effectiveCoverUri)
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
