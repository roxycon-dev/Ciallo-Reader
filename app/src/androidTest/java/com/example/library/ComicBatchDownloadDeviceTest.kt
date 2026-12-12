package com.example.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.AliceSwSource
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.shelf.downloadedComicShelfEntries
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections
import java.util.UUID

/** Use the real scheduler, database and local import path without contacting any source. */
@RunWith(AndroidJUnit4::class)
class ComicBatchDownloadDeviceTest {
    @Test fun doubleTapAndFillMissingProduceOneOrderedCopyPerChapter() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = AppDatabase.getDatabase(app)
        val dao = db.bookDao()
        val key = UUID.randomUUID().toString()
        val image = File(app.cacheDir, "$key.png")
        val bitmap = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        try {
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
        val calls = Collections.synchronizedList(mutableListOf<String>())
        val source = object : ComicSource by AliceSwSource(app) {
            override val id = "batch-fixture-$key"
            override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> {
                calls.add(chapterId)
                if (chapterId == "z") delay(420)
                return SourceResult.Success(listOf(image.toURI().toString()))
            }
        }
        val book = SearchBook(key, source.id, "整本下载样书", "作者", format = "comic")
        val catalog = listOf(
            ComicChapter("z", "第10话", "上卷", 1f),
            ComicChapter("a", "第2话", "上卷", 2f),
            ComicChapter("m", "第1话", "下卷", 3f),
            ComicChapter("link", "外链", order = 4f, external = true),
        )
        val ids = catalog.map { ComicDownloadManager.taskId(book, it.id) }
        fun enqueue(chapters: List<ComicChapter>) {
            ComicDownloadManager.startBatch(app, db, book, chapters, source, catalog)
        }
        suspend fun waitForChapters(count: Int) {
            val tasks = withTimeout(45_000) {
                ComicDownloadManager.tasks.first { rows ->
                    ids.take(count).all { rows[it]?.status in setOf(ComicDownloadStatus.SUCCESS,
                        ComicDownloadStatus.PAUSED, ComicDownloadStatus.FAILED) }
                }
            }
            ids.take(count).forEach { id ->
                val task = requireNotNull(tasks[id])
                assertEquals(task.error, ComicDownloadStatus.SUCCESS, task.status)
            }
        }
        val scenario = ActivityScenario.launch(ComicReaderTestActivity::class.java)
        try {
            enqueue(catalog.take(1))
            waitForChapters(1)
            enqueue(catalog.reversed() + catalog[1])
            enqueue(catalog)
            waitForChapters(3)
            assertEquals(listOf("a", "m", "z"), calls.sorted())
            assertNull(db.downloadTaskDao().getTaskById(ids.last()))
            val saved = dao.downloadedComicChapters(book.sourceId, key)
            assertEquals(3, saved.size)
            val entry = downloadedComicShelfEntries(saved).single()
            assertEquals(listOf("z", "a", "m"), entry.orderedChapters().map { it.comicChapterId })
            assertEquals(listOf("a", "z", "m"), entry.orderedChapters(true).map { it.comicChapterId })
            assertEquals("z", entry.readingTarget(false).comicChapterId)
            assertEquals("a", entry.readingTarget(true).comicChapterId)
            for (record in saved) {
                val page = dao.getChaptersListForBook(record.id).single()
                assertArrayEquals(image.readBytes(), File(page.content).readBytes())
            }
        } finally {
            ids.forEach { ComicDownloadManager.cancel(it) }
            withTimeout(30_000) {
                while (ids.any { ComicDownloadManager.tasks.value.containsKey(it) }) delay(50)
            }
            for (record in dao.downloadedComicChapters(book.sourceId, key)) {
                dao.deleteChaptersForBook(record.id)
                dao.deleteBook(record)
                record.coverUri?.let { File(it).delete() }
                val dir = ComicDownloadManager.directory(app, ComicDownloadManager.taskId(book,
                    requireNotNull(record.comicChapterId)))
                if (record.filePath == dir.absolutePath) dir.deleteRecursively()
            }
            image.delete()
            scenario.close()
        }
    }
}
