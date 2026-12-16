package com.example.transfer

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.*
import com.example.data.favorite.FavoriteEntity
import com.example.ui.plateCoverChoices
import com.example.ui.privatePlateCover
import com.example.ui.readingPlate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Calendar
import java.util.UUID
import java.util.zip.ZipFile

/** Two private roots and an isolated Room instance. No user's shelf, downloads or gallery involved. */
@RunWith(AndroidJUnit4::class)
class CustomCoverArchiveDeviceTest {
    @Test fun selectedArchiveRestoresSharedArtworkAcrossRootsAndRendersThePlate() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val root = File(base.cacheDir, "cover-test-${UUID.randomUUID()}").apply { mkdirs() }
        val stores = mutableSetOf<String>()
        fun device(id: String) = object : ContextWrapper(base) {
            override fun getFilesDir() = File(root, "$id/files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "$id/cache").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("${root.name}-$id-$name".also { stores.add(it) }, mode)
        }
        val sender = device("sender")
        val receiver = device("receiver")
        val instance = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val previous = instance.get(null)
        val db = Room.inMemoryDatabaseBuilder(base, AppDatabase::class.java).allowMainThreadQueries().build()
        instance.set(null, db)
        try {
            val customDir = File(sender.filesDir, "custom_covers").apply { mkdirs() }
            val image = File(customDir, "work_0123456789ab_0123abcd.jpg")
            val bitmap = Bitmap.createBitmap(720, 1008, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff1555ee.toInt())
            image.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            bitmap.recycle()
            val bytes = image.readBytes()
            File(customDir, ".tmp_job").writeBytes(bytes)
            File(customDir, "book_9_abcd0123.jpg").writeBytes(bytes)
            val book = Book(title = "海潮", filePath = "", totalChapters = 1, customCoverUri = image.path)
            db.bookDao().insertBookWithChapters(book,
                listOf(Chapter(bookId = 0, chapterOrder = 0, title = "序", content = "海上有潮。")))
            db.favoriteDao().insertFavorite(FavoriteEntity("source", "comic", book.title,
                coverUrl = "https://example.invalid/original", customCoverPath = image.path))
            val archive = File(root, "cover.zip")
            val selection = ExportSelection(setOf(TransferCategory.BOOKS, TransferCategory.FAVORITES))
            BackupManager(sender, PreferencesManager(sender)).exportArchive(archive, selection)
            ZipFile(archive).use { zip ->
                val files = zip.entries().asSequence().map { it.name }.filter { "custom_covers" in it }.toList()
                assertEquals(listOf("files/custom_covers/${image.name}"), files)
                val raw = zip.getInputStream(zip.getEntry("database.rows")).bufferedReader().use { it.readText() }
                assertTrue(raw.contains("@FILES@"))
                assertFalse(raw.contains("sender"))
            }
            val sql = db.openHelper.writableDatabase
            ArchiveRows.tables.asReversed().forEach { sql.execSQL("DELETE FROM `$it`") }
            assertTrue(customDir.deleteRecursively())
            val manager = BackupManager(receiver, PreferencesManager(receiver))
            manager.importArchive(archive, ImportMode.MERGE)
            val restored = db.bookDao().getAllBooksSync().single()
            val favorite = db.favoriteDao().allFavoritesSync().single()
            val path = requireNotNull(restored.customCoverUri)
            assertEquals(path, favorite.effectiveCoverPath)
            assertEquals("https://example.invalid/original", favorite.coverUrl)
            assertEquals(File(receiver.filesDir, "custom_covers"), File(path).parentFile)
            assertArrayEquals(bytes, File(path).readBytes())
            assertEquals(1, File(path).parentFile!!.listFiles()!!.size)
            val day = Calendar.getInstance()
            val plate = readingPlate(0, emptyMap(), day, day, 0, false)
            val records = listOf(ReadingRecord(1, restored.id, book.title, plate.firstDay, 60))
            val category = CategoryEntity(1, book.category)
            val choices = plateCoverChoices(plate, records, listOf(restored), listOf(category), false)
            assertEquals(path, choices.single().path)
            assertTrue(plateCoverChoices(plate, records, listOf(restored),
                listOf(category.copy(isProtected = true)), false).isEmpty())
            val decoded = requireNotNull(privatePlateCover(receiver, choices.single().path))
            assertTrue(android.graphics.Color.blue(decoded.getPixel(2, 2)) > 225)
            decoded.recycle()
            assertNull(privatePlateCover(receiver, File(receiver.filesDir, "unowned.jpg")
                .apply { writeBytes(bytes) }.path))
            val second = File(root, "second.zip")
            manager.exportArchive(second, selection)
            db.favoriteDao().clearCustomCovers()
            manager.importArchive(second, ImportMode.MERGE)
            assertEquals(path, db.bookDao().getAllBooksSync().single().customCoverUri)
            assertArrayEquals(bytes, File(requireNotNull(db.favoriteDao().allFavoritesSync().single().customCoverPath)).readBytes())
            ArchiveImporter.import(receiver, second, ImportMode.REPLACE) {}
            assertTrue(path in ImportJournal.undoArtwork(receiver.filesDir))
            val replaced = db.bookDao().getAllBooksSync().single()
            assertNotEquals(path, replaced.customCoverUri)
            assertEquals(replaced.customCoverUri, db.favoriteDao().allFavoritesSync().single().customCoverPath)
            assertArrayEquals(bytes, File(requireNotNull(replaced.customCoverUri)).readBytes())
        } finally {
            instance.set(null, previous)
            db.close()
            stores.forEach { base.deleteSharedPreferences(it) }
            root.deleteRecursively()
        }
    }
}
