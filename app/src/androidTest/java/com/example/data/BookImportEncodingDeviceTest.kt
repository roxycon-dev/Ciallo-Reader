package com.example.data

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.example.MainViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.Charset

/** End-to-end TXT import: the detector, private file URL and Room chapter rows all agree. */
@RunWith(AndroidJUnit4::class)
class BookImportEncodingDeviceTest {
    @Test
    fun legacyDocumentsAndChapterZipReachTheReaderAsText() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        val batch = java.util.UUID.randomUUID().toString()
        val dir = File(app.cacheDir, "share_temp/$batch").apply { mkdirs() }
        try {
            val repo = BookRepository(app, db.bookDao(), db)
            suspend fun chapters(file: File): List<Chapter> {
                val uri = FileProvider.getUriForFile(app, app.packageName + ".fileprovider", file)
                val book = repo.importBookFromUri(uri, file.name).getOrThrow()
                assertFalse(book.isComic)
                return db.bookDao().getChaptersListForBook(book.id)
            }
            val rtf = File(dir, "word.doc").apply {
                writeText("""{\rtf1\ansi\ansicpg936 Chapter IX\par \'d6\'d0\'ce\'c4 \u20320?\u22909? $batch}""")
            }
            assertEquals("中文 你好 $batch", chapters(rtf).single().content)
            val odt = File(dir, "book.odt")
            ZipOutputStream(odt.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("content.xml"))
                zip.write("""<office:document-content xmlns:office="urn:office" xmlns:text="urn:text"><office:body><text:h>第一章 你好</text:h><text:p>$batch</text:p></office:body></office:document-content>""".toByteArray())
                zip.closeEntry()
            }
            assertEquals(batch, chapters(odt).single().content)
            val bundle = File(dir, "打包.zip")
            ZipOutputStream(bundle.outputStream()).use { zip ->
                for (n in listOf(10, 2)) {
                    zip.putNextEntry(ZipEntry("目录/$n.txt"))
                    zip.write("这是第 $n 份正文 $batch".toByteArray(Charsets.UTF_16))
                    zip.closeEntry()
                }
            }
            val parts = chapters(bundle)
            assertEquals(listOf("2", "10"), parts.map { it.title })
            assertTrue(parts.first().content.contains("这是第 2 份正文"))
        } finally {
            db.bookDao().getAllBooksSync().forEach { File(requireNotNull(Uri.parse(it.filePath).path)).delete() }
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun twoImmediateSelectionsAreQueuedAndRetryOnlyReopensFailures() = runBlocking {
        val runner = InstrumentationRegistry.getInstrumentation()
        val app = runner.targetContext.applicationContext as Application
        val store = ViewModelStore()
        val batch = java.util.UUID.randomUUID().toString()
        val folder = File(app.cacheDir, "share_temp/$batch").apply { mkdirs() }
        val files = (1..4).map { File(folder, "$batch-$it.txt").apply { writeText("正文 $batch $it") } }
        files[1].writeBytes(byteArrayOf(80, 75, 3, 4))
        val uris = files.map { FileProvider.getUriForFile(app, app.packageName + ".fileprovider", it) }
        lateinit var model: MainViewModel
        runner.runOnMainSync {
            model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[MainViewModel::class.java]
        }
        try {
            runner.runOnMainSync {
                model.importBooks(uris.take(2), DEFAULT_CATEGORY)
                model.importBooks(uris.drop(2), DEFAULT_CATEGORY)
            }
            val first = withTimeout(30_000) { model.importReport.filterNotNull().first() }
            assertEquals(first.report.message(), 1, first.report.failed)
            assertEquals(1, first.report.succeeded)
            runner.runOnMainSync { model.clearImportReport() }
            val second = withTimeout(30_000) { model.importReport.filterNotNull().first() }
            assertEquals(second.report.message(), 2, second.report.succeeded)
            files[0].delete()
            files[1].writeText("修好的正文 $batch")
            runner.runOnMainSync {
                model.clearImportReport()
                requireNotNull(first.retry).invoke()
            }
            // The retry is one document, so success is delivered as a status message.
            withTimeout(30_000) { model.importStatusMessage.filterNotNull().first() }
            val books = AppDatabase.getDatabase(app).bookDao().getAllBooksSync()
            assertEquals(4, books.count { it.title.startsWith(batch) })
        } finally {
            runner.runOnMainSync { store.clear() }
            AppDatabase.getDatabase(app).bookDao().getAllBooksSync()
                .filter { it.title.startsWith(batch) }.forEach { model.repository.deleteBook(it) }
            folder.deleteRecursively()
        }
    }

    @Test
    fun providerBatchRetriesBrokenFileAndKeepsOneCopyPerBook() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        val batch = java.util.UUID.randomUUID().toString()
        val folder = File(app.cacheDir, "share_temp/$batch").apply { mkdirs() }
        val repository = BookRepository(app, db.bookDao(), db)
        val comic = File(folder, "无后缀")
        val novel = File(folder, "长篇.txt")
        val repaired = File(folder, "重试.epub")
        val text = "第一章 " + "正文😀".repeat(50_000) + batch
        try {
            novel.writeText(text)
            repaired.writeBytes(byteArrayOf(80, 75, 3, 4))
            ZipOutputStream(comic.outputStream(), Charset.forName("GBK")).use { zip ->
                for (number in listOf(10, 2)) {
                    zip.putNextEntry(ZipEntry("第一卷/$number.png"))
                    zip.write("$batch-$number".toByteArray())
                    zip.closeEntry()
                }
            }
            suspend fun runBatch() = importBookBatch(listOf(novel, repaired, comic), {}) { file, report ->
                val uri = FileProvider.getUriForFile(app, app.packageName + ".fileprovider", file)
                val name = IncomingIntentRouter.displayName(app.contentResolver, uri)
                report(name)
                repository.importBookFromUri(uri, name).getOrThrow()
            }
            val first = runBatch()
            assertEquals(first.message(), 2, first.succeeded)
            assertEquals(1, first.failed)
            assertTrue(first.failures.single().contains(repaired.name))
            ZipOutputStream(repaired.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("book.opf"))
                zip.write("""<package><manifest><item id="c" href="page.xhtml"/></manifest><spine><itemref idref="c"/></spine></package>""".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("page.xhtml"))
                zip.write("<html><body><p>$batch</p></body></html>".toByteArray())
                zip.closeEntry()
            }
            val second = runBatch()
            assertEquals(second.message(), 0, second.failed)
            val books = db.bookDao().getAllBooksSync()
            assertEquals(3, books.size)
            val pages = db.bookDao().getChaptersListForBook(books.single { it.isComic }.id)
            assertEquals(listOf("$batch-2", "$batch-10"), pages.map { File(it.content).readText() })
            val parts = db.bookDao().getChaptersListForBook(books.single { it.filePath.endsWith(".txt") }.id)
            assertEquals(text, parts.joinToString("") { it.content })
        } finally {
            for (book in db.bookDao().getAllBooksSync()) {
                if (book.isComic) File(book.filePath).deleteRecursively()
                else File(requireNotNull(Uri.parse(book.filePath).path)).delete()
                book.coverUri?.let { File(it).delete() }
            }
            db.close()
            folder.deleteRecursively()
        }
    }

    @Test
    fun gbkTextImportsAsReadableChinese() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val file = File(app.cacheDir, "charset-import-${System.nanoTime()}.txt")
        testAssets.open("charset_gbk_novel_sample.bin").use { input ->
            file.outputStream().use(input::copyTo)
        }
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
            val chapters = db.bookDao().getChaptersListForBook(book.id)
            val text = chapters.joinToString("\n") { "${it.title}\n${it.content}" }
            assertTrue(text.contains("声明：本书为奇书网"))
            assertTrue(text.contains("被驱逐的高手"))
            assertFalse(text.contains("츠："))
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test
    fun commonTxtEncodingsImportWithoutMojibake() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val files = mutableListOf<File>()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val cases = listOf(
                Triple("utf8", "第一章 被驱逐的高手\n“卡卡卡，嗒嗒……”一双灵巧的手飞舞着。", "被驱逐的高手"),
                Triple("gbk", "第一章 被驱逐的高手\n“卡卡卡，嗒嗒……”一双灵巧的手飞舞着。", "被驱逐的高手"),
                Triple("big5", "第一章 被驅逐的高手\n「卡卡卡，嗒嗒……」一雙靈巧的手飛舞著。", "被驅逐的高手"),
                Triple("sjis", "第一章 追放された達人\n「カカカ、タタ……」器用な手が飛び回る。", "追放された達人"),
                Triple("euckr", "제1장 추방당한 고수\n“카카카, 다다……” 한 쌍의 능숙한 손이 움직였다.", "추방당한 고수")
            )
            for ((name, text, marker) in cases) {
                val bytes = when (name) {
                    "utf8" -> text.toByteArray(Charsets.UTF_8)
                    "gbk" -> text.toByteArray(Charset.forName("GB18030"))
                    "big5" -> text.toByteArray(Charset.forName("Big5"))
                    "sjis" -> text.toByteArray(Charset.forName("Shift_JIS"))
                    else -> text.toByteArray(Charset.forName("EUC-KR"))
                }
                val file = File(app.cacheDir, "charset-${name}-${System.nanoTime()}.txt")
                file.writeBytes(bytes)
                files += file
                val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
                val stored = db.bookDao().getChaptersListForBook(book.id)
                    .joinToString("\n") { "${it.title}\n${it.content}" }
                assertTrue("$name should contain its original marker", stored.contains(marker))
                assertFalse("$name must not contain replacement characters", stored.contains('\uFFFD'))
            }
        } finally {
            db.close()
            files.forEach { it.delete() }
        }
    }

    @Test
    fun realUtf8BooksImportWithoutMojibake() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val files = mutableListOf<File>()
        try {
            val repository = BookRepository(app, db.bookDao(), db)
            val cases = listOf(
                "charset_utf8_novel_sample.bin" to "沈策",
                "charset_utf8_resume_sample.bin" to "家教简历"
            )
            for ((asset, marker) in cases) {
                val file = File(app.cacheDir, "utf8-$asset-${System.nanoTime()}.txt")
                testAssets.open(asset).use { input -> file.outputStream().use(input::copyTo) }
                files += file
                val book = repository.importBookFromUri(Uri.fromFile(file), file.name).getOrThrow()
                val stored = db.bookDao().getChaptersListForBook(book.id)
                    .joinToString("\n") { "${it.title}\n${it.content}" }
                assertTrue("$asset should contain $marker", stored.contains(marker))
                assertFalse("$asset must not contain replacement characters", stored.contains('\uFFFD'))
            }
        } finally {
            db.close()
            files.forEach { it.delete() }
        }
    }
}
