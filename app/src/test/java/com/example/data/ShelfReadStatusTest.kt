package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShelfReadStatusTest {
    @Test fun explicitMultiSelectDoesNotNeedAnActiveReaderOrOverwriteLocation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.bookDao()
            val repo = BookRepository(context, dao, db)
            val a = Book(id = 5, title = "A", filePath = "a.txt", currentChapterIndex = 3,
                totalChapters = 12, scrollOffset = 888, lastReadTime = 1300)
            val b = a.copy(id = 6, title = "B", filePath = "b.cbz", contentType = "COMIC")
            dao.insertBook(a)
            dao.insertBook(b)
            val epoch = ContentMutationGate.epoch
            repo.markBookFinished(a.copy(addedTime = a.addedTime + 1), epoch)
            repo.markBookFinished(b.copy(filePath = "different.cbz"), epoch)
            repo.markBookFinished(a, epoch - 1)
            assertEquals(a, dao.getBookById(a.id))
            assertEquals(b, dao.getBookById(b.id))
            listOf(a, b, a).forEach { repo.markBookFinished(it, epoch) }
            assertEquals(a.copy(isFinished = true), dao.getBookById(a.id))
            assertEquals(b.copy(isFinished = true), dao.getBookById(b.id))
            repo.updateBookProgress(a.id, 4, 9, false, epoch)
            assertTrue(requireNotNull(dao.getBookById(a.id)).isFinished)
        } finally {
            db.close()
        }
    }
}
