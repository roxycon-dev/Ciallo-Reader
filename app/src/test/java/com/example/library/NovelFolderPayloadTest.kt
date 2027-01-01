package com.example.library

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.io.File
import org.xmlpull.v1.XmlPullParser
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.UNSUPPORTED_CHAPTER_TITLE
import com.example.download.DownloadManager
import com.example.download.DownloadStatus
import com.example.download.DownloadTaskEntity
import com.example.source.SearchBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NovelFolderPayloadTest {
    @Test fun databaseOnlyNovelResolvesThroughCompletedTaskAndExportsEvenShortText() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        val instance = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val original = instance.get(null)
        instance.set(null, db)
        try {
            val dao = db.bookDao()
            val book = dao.insertBookWithChapters(Book(title = "测试作品", filePath = "missing.txt",
                sourceId = "fixture", comicId = "book"), listOf(
                Chapter(bookId = 0, chapterOrder = 0, title = "第一章", content = "短篇测试正文。")
            ))
            val placeholder = dao.insertBookWithChapters(Book(title = "占位", filePath = "missing.kfx"),
                listOf(Chapter(bookId = 0, chapterOrder = 0, title = UNSUPPORTED_CHAPTER_TITLE, content = "")))
            assertTrue(dao.hasReadableTextChapters(book.id))
            assertFalse(dao.hasReadableTextChapters(placeholder.id))
            val taskId = DownloadManager.taskId("fixture", "book")
            db.downloadTaskDao().insertOrUpdate(DownloadTaskEntity(taskId, "fixture", book.title, "", null,
                "", "txt", DownloadStatus.COMPLETED, filePath = book.filePath))
            assertEquals(book.id, BookFolderAccess.resolveNovel(app, taskId)?.id)
            assertEquals(book.id, BookFolderAccess.resolveNovel(app, SearchBook("book", "fixture", book.title, ""))?.id)
            val prepared = runCatching { BookShareHelper.prepareShareIntent(app, listOf(book), databaseTextOnly = true) }
            val exported = app.cacheDir.resolve("share_temp").listFiles().orEmpty()
                .single { it.name.endsWith("_测试作品.txt") }
            assertEquals("第一章\n\n短篇测试正文。\n\n", exported.readText())
            // Verify the actual manifest + XML grant path on every host. Robolectric
            // on Windows inherits File's backslash paths, while AndroidX FileProvider
            // requires slash-delimited canonical roots (see AppUpdatePackageTest).
            val authority = "${app.packageName}.fileprovider"
            val provider = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)!!
            assertTrue(provider.grantUriPermissions)
            assertEquals(com.example.R.xml.file_paths, provider.metaData.getInt("android.support.FILE_PROVIDER_PATHS"))
            var covered = false
            app.resources.getXml(com.example.R.xml.file_paths).use { xml ->
                while (xml.eventType != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType == XmlPullParser.START_TAG && xml.name == "cache-path") {
                        val root = File(app.cacheDir, xml.getAttributeValue(null, "path")).canonicalFile.toPath()
                        covered = covered || exported.canonicalFile.toPath().startsWith(root)
                    }
                    xml.next()
                }
            }
            assertTrue("Exported TXT must be in a granted real provider root", covered)
            if (File.separatorChar != '/' && prepared.isFailure) {
                val failure = prepared.exceptionOrNull()!!
                // Coroutines may copy/wrap the exception while restoring its
                // stack trace across Dispatchers.IO. Require the precise original
                // host-only failure in the cause chain rather than its depth.
                assertTrue(failure is IllegalStateException)
                val platformFailure = generateSequence(failure) { it.cause }.take(16).firstOrNull { cause ->
                    cause is IllegalArgumentException &&
                        cause.message.orEmpty().contains("Failed to find configured root that contains") &&
                        cause.message.orEmpty().contains(exported.canonicalPath) &&
                        cause.stackTrace.any { it.className.startsWith("androidx.core.content.FileProvider") }
                }
                assertNotNull("Unexpected export failure: ${failure.stackTraceToString()}", platformFailure)
            } else {
                val intent = prepared.getOrThrow()
                assertEquals(Intent.ACTION_SEND, intent.action)
                assertEquals("text/plain", intent.type)
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
                assertEquals("content", uri.scheme)
                assertEquals(authority, uri.authority)
                assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
                assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            }
        } finally {
            instance.set(null, original)
            db.close()
        }
    }
}
