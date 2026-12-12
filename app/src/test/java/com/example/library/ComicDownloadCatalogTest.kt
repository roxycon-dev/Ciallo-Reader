package com.example.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.shelf.downloadedComicShelfEntries
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ComicDownloadCatalogTest {
    private val book = SearchBook("series", "test", "作品 / 一", "作者")
    private val first = ComicChapter("z", "第1话", "上卷", 1f)
    private val second = ComicChapter("a", "第1话", "下卷", 9f)
    private val prologue = ComicChapter("x", "序", "上卷", 0f)
    private val catalog = listOf(second, first, prologue)

    private fun saved(chapter: ComicChapter) = Book(
        title = ComicDownloadCatalog.title(book, chapter), sourceId = book.sourceId, comicId = book.id,
        filePath = "/test/" + ComicDownloadManager.directoryName(ComicDownloadManager.taskId(book, chapter.id)),
        contentType = "COMIC", currentChapterIndex = 2, scrollOffset = 67,
    )

    @Test fun sameTitleInTwoVolumesDoesNotSuppressTheOtherDownload() {
        val known = saved(first).copy(comicChapterId = first.id)
        assertEquals(setOf("z"), ComicDownloadCatalog.downloadedIds(book, catalog, listOf(known)))
        assertTrue(ComicDownloadCatalog.downloadedIds(book, catalog, listOf(saved(first))).isEmpty())
        assertEquals(setOf("x"), ComicDownloadCatalog.downloadedIds(book, catalog, listOf(saved(prologue))))
        assertTrue(ComicDownloadCatalog.downloadedIds(book, catalog, listOf(known.copy(sourceId = "other"))).isEmpty())
    }

    @Test fun persistedTaskSurvivesRestartWithAndWithoutCatalogMetadata() {
        val original = ComicDownloadTask(second.id, book, second, ComicDownloadStatus.PAUSED, 0.25f, catalogIndex = 2)
        val descriptor = ComicDownloadManager.encode(original)
        assertEquals(original, ComicDownloadManager.decode(descriptor))
        descriptor.getJSONObject("chapter").remove("catalogIndex")
        assertNull(ComicDownloadManager.decode(descriptor).catalogIndex)
    }

    @Test fun aBrokenDescriptorCannotBlockUnrelatedDownloadsOrClaimAnotherBook() {
        val task = ComicDownloadTask(second.id, book, second, ComicDownloadStatus.PAUSED, 0.25f, catalogIndex = 2)
        val row = com.example.download.DownloadTaskEntity(
            ComicDownloadManager.taskId(book, second.id), book.sourceId, book.title, book.author, null,
            ComicDownloadManager.encode(task).toString(), "comic", com.example.download.DownloadStatus.PAUSED,
            filePath = "test"
        )
        val rows = listOf(row.copy(id = "bad", downloadUrl = "{"), row, row.copy(id = "wrong"))
        assertEquals(mapOf(row.id to task), ComicDownloadManager.restoreRows(rows))
    }

    @Test fun oldDownloadsUseExactDirectoriesAndReconcileNewCatalogWithoutChangingProgress() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            db.bookDao().insertBook(saved(second))
            db.bookDao().insertBook(saved(first))
            ComicDownloadCatalog.reconcile(db, book, catalog)
            val entries = db.bookDao().downloadedComicChapters(book.sourceId, book.id)
            val sorted = downloadedComicShelfEntries(entries.reversed()).single().orderedChapters()
            assertEquals(listOf("z", "a"), sorted.map { it.comicChapterId })
            assertEquals(listOf(1, 2), sorted.map { it.comicChapterIndex })
            assertEquals(listOf("上卷", "下卷"), sorted.map { it.comicVolume })
            assertTrue(sorted.all { it.currentChapterIndex == 2 && it.scrollOffset == 67 })
            ComicDownloadCatalog.reconcile(db, book, catalog + ComicChapter("new", "插曲", order = 7f))
            val refreshed = db.bookDao().downloadedComicChapters(book.sourceId, book.id)
            assertEquals(3, refreshed.single { it.comicChapterId == "a" }.comicChapterIndex)
        } finally {
            db.close()
        }
    }
}
