package com.example.library

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.download.*
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.SearchBook
import com.example.source.SourceResult
import com.example.source.impl.AliceSwSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Full product route and actual Room/WorkManager transitions; run only on an offline test emulator. */
@RunWith(AndroidJUnit4::class)
class DownloadQueueActionsDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun queueHeaderPausesAndResumesNovelAndComicWithoutRetryingTerminalRows() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        check(app.getSystemService(ConnectivityManager::class.java).activeNetwork == null) { "Disconnect fixture emulator first" }
        val prefs = app.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)
        val orig = prefs.all["has_seen_onboarding"] as? Boolean
        val welcome = prefs.all["has_seen_welcome"] as? Boolean
        val quality = prefs.all["render_quality"] as? Int
        prefs.edit().putBoolean("has_seen_onboarding", true).putBoolean("has_seen_welcome", true)
            .putInt("render_quality", 2).commit()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val db = AppDatabase.getDatabase(app)
        val dao = db.downloadTaskDao()
        val key = UUID.randomUUID().toString()
        val sourceId = "queue-fixture-$key"
        val activeId = DownloadManager.taskId(sourceId, "active")
        val pausedId = DownloadManager.taskId(sourceId, "paused")
        val doneId = DownloadManager.taskId(sourceId, "done")
        val failedId = DownloadManager.taskId(sourceId, "failed")
        val book = SearchBook("comic", sourceId, "纸舟漫画 · 队列验证", "", format = "comic")
        val chapter = ComicChapter("ch-a", "第 1 话", order = 1f)
        val comicId = ComicDownloadManager.taskId(book, chapter.id)
        lateinit var model: LibraryViewModel
        scenario.onActivity { model = ViewModelProvider(it)[LibraryViewModel::class.java] }
        val work = androidx.work.WorkManager.getInstance(app)
        val root = File(app.filesDir, "downloads").apply { mkdirs() }
        val files = mutableListOf<File>()
        try {
            val source = object : ComicSource by AliceSwSource(app) {
                override val id = sourceId
                override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> =
                    throw AssertionError("Offline fixture should not issue page loads")
            }
            model.sourceManager.registerSource(source)
            model.downloadManager.enqueueDownload(DownloadRequest(
                bookId = "active", title = "海岸小说 · 队列验证", author = "", sourceId = sourceId,
                downloadUrl = "https://fixture.invalid/book.txt", format = "txt", coverUrl = null,
            )).join()
            val active = requireNotNull(dao.getTaskById(activeId))
            val partial = File(root, "${File(active.filePath).nameWithoutExtension}.tmp").apply { writeBytes(ByteArray(2_048) { 7 }) }
            files += partial
            val kept = File(root, "$key-completed.txt").apply { writeText("离线样书，不能被队列操作删除。") }
            files += kept
            dao.insertOrUpdate(active.copy(id = pausedId, title = "已有暂停小说", status = DownloadStatus.PAUSED,
                filePath = File(root, "$key-paused.txt").path, downloadedBytes = 512, totalBytes = 1024, progress = .5f))
            dao.insertOrUpdate(active.copy(id = doneId, title = "已完成小说记录", status = DownloadStatus.COMPLETED,
                filePath = kept.path, downloadedBytes = kept.length(), totalBytes = kept.length(), progress = 1f))
            dao.insertOrUpdate(active.copy(id = failedId, title = "失败小说记录", status = DownloadStatus.FAILED,
                filePath = File(root, "$key-failed.txt").path, errorMessage = "合成失败记录"))
            ComicDownloadManager.start(app, db, book, chapter, source, listOf(chapter))
            withTimeout(30_000) { model.comicDownloadTasks.first { it[comicId]?.status == ComicDownloadStatus.DOWNLOADING } }
            withTimeout(30_000) { model.allDownloadTasks.first { rows -> rows.any { it.id == failedId } } }

            compose.waitUntil(45_000) { compose.onAllNodesWithText("书库").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("书库").onFirst().performClick()
            compose.waitUntil(45_000) { compose.onAllNodesWithTag("download_tasks_entry").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("download_tasks_entry").performClick()
            compose.waitUntil(25_000) { compose.onAllNodesWithTag("download_pause_all").fetchSemanticsNodes().isNotEmpty() }

            val pause = compose.onNodeWithTag("download_pause_all")
            val resume = compose.onNodeWithTag("download_resume_all")
            pause.assertIsDisplayed().assertIsEnabled()
            resume.assertIsDisplayed().assertIsEnabled()
            saveQueuePreview(app, "download-queue-mixed.png")
            pause.performClick()
            withTimeout(45_000) {
                model.downloadQueueFeedback.first { it.finished == DownloadQueueAction.Pause && it.outcome?.changed == 2 }
            }
            pause.assertIsNotEnabled()
            resume.assertIsEnabled()
            compose.onNodeWithText("下载已暂停，进度已保留").assertIsDisplayed()
            saveQueuePreview(app, "download-queue-paused.png")
            assertEquals(2048L, dao.getTaskById(activeId)?.downloadedBytes)
            assertEquals(DownloadStatus.PAUSED, dao.getTaskById(comicId)?.status)

            resume.performClick()
            withTimeout(45_000) {
                model.downloadQueueFeedback.first { it.finished == DownloadQueueAction.Resume && it.outcome?.changed == 3 }
            }
            pause.assertIsEnabled()
            resume.assertIsNotEnabled()
            assertEquals(DownloadStatus.PENDING, dao.getTaskById(activeId)?.status)
            assertEquals(2048L, dao.getTaskById(activeId)?.downloadedBytes)
            assertEquals(DownloadStatus.PENDING, dao.getTaskById(pausedId)?.status)
            assertEquals(512L, dao.getTaskById(pausedId)?.downloadedBytes)
            assertEquals(DownloadStatus.DOWNLOADING, dao.getTaskById(comicId)?.status)
            assertEquals(DownloadStatus.FAILED, dao.getTaskById(failedId)?.status)
            assertEquals("合成失败记录", dao.getTaskById(failedId)?.errorMessage)
            assertEquals(DownloadStatus.COMPLETED, dao.getTaskById(doneId)?.status)
            assertTrue(kept.isFile)
            assertEquals(2048L, partial.length())
        } finally {
            scenario.close()
            if (orig == null) prefs.edit().remove("has_seen_onboarding").commit()
            else prefs.edit().putBoolean("has_seen_onboarding", orig).commit()
            prefs.edit().apply {
                if (welcome == null) remove("has_seen_welcome") else putBoolean("has_seen_welcome", welcome)
                if (quality == null) remove("render_quality") else putInt("render_quality", quality)
            }.commit()
            for (id in listOf(activeId, pausedId, doneId, failedId)) {
                work.cancelUniqueWork("download_$id").result.get()
                dao.deleteTaskById(id)
                DownloadProgressBroadcaster.removeState(id)
            }
            ComicDownloadManager.cancel(comicId)
            withTimeout(20_000) { ComicDownloadManager.tasks.first { comicId !in it } }
            files.forEach { it.delete() }
        }
    }

    private fun saveQueuePreview(app: Application, filename: String) {
        compose.mainClock.advanceTimeBy(350)
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(app.filesDir, filename).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
