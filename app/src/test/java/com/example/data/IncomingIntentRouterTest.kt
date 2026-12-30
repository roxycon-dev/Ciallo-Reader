package com.example.data

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class IncomingIntentRouterTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun recognizesBookExtensionsAndOpaqueProviderNames() {
        val router = IncomingIntentRouter
        for (name in listOf("奥术神座.txt", "TITLE.EPUB", "scan.pdf", "comic.cbz", "book.azw3", "book.fb2", "book.markdown")) {
            assertEquals(IncomingIntentRouter.Format(IncomingIntentRouter.Kind.Book, name),
                router.classify(name, "application/octet-stream", null))
        }
        assertEquals("123.epub", router.classify("123", "application/epub+zip", "application/octet-stream").name)
        assertEquals("123.txt", router.classify("123", null, "text/plain").name)
        assertEquals(IncomingIntentRouter.Kind.Backup, router.classify("foo.CIALLO", null, null).kind)
        assertEquals(IncomingIntentRouter.Kind.Backup, router.classify("foo", null, "application/vnd.ciallo.backup").kind)
        assertEquals(IncomingIntentRouter.Kind.InspectZip, router.classify("arc.zip", null, null).kind)
        assertEquals(IncomingIntentRouter.Kind.InspectZip, router.classify("opaque", "application/octet-stream", null).kind)
    }

    @Test fun checksCialloManifestAndRecognizesOrdinaryZipBooks() {
        val router = IncomingIntentRouter
        val backup = zip("backup.zip", "manifest.json" to """{"format":"ciallo-transfer","version":2}""")
        val comic = zip("comic.zip", "manifest.json" to """{"format":"comic"}""", "001.jpg" to "page")
        val epub = zip("opaque", "META-INF/container.xml" to "<container/>")
        val legacy = zip("legacy.zip", "settings.json" to "{}", "database.rows" to """{"version":1,"schema":12}""")
        assertEquals(IncomingIntentRouter.Kind.Backup, router.inspectZip(backup, backup.name).kind)
        assertEquals(IncomingIntentRouter.Kind.Backup, router.inspectZip(legacy, legacy.name).kind)
        assertEquals(IncomingIntentRouter.Format(IncomingIntentRouter.Kind.Book, comic.name), router.inspectZip(comic, comic.name))
        assertEquals("opaque.epub", router.inspectZip(epub, epub.name).name)
    }

    @Test fun extractsOpenAndShareUrisInOrderWithoutReplayingHistory() {
        val router = IncomingIntentRouter
        val a = Uri.parse("content://provider/books/1")
        val b = Uri.parse("file:///sdcard/Download/book.epub")
        val link = Uri.parse("ciallo://detail/work")
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(a, "text/plain")
        assertEquals(IncomingIntentRouter.Request(listOf(a), "text/plain", false), router.extract(view))
        assertNull(router.extract(Intent(view).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(router.extract(Intent(Intent.ACTION_VIEW, link)))

        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, a)
            .apply { clipData = ClipData.newRawUri("shared book", a) }
        assertEquals(IncomingIntentRouter.Request(listOf(a), "text/plain", false), router.extract(send))
        send.removeExtra(Intent.EXTRA_STREAM)
        assertEquals(listOf(a), router.extract(send)?.uris)
        val multiple = Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/octet-stream")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(b, a, b))
            .apply { clipData = ClipData.newRawUri("shared books", a).also { it.addItem(ClipData.Item(link)) } }
        assertEquals(IncomingIntentRouter.Request(listOf(b, a), "application/octet-stream", true), router.extract(multiple))
        assertTrue(router.extract(Intent(Intent.ACTION_SEND_MULTIPLE)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a)))!!.batch)
    }

    @Test fun manifestAdvertisesOpenWithShareAndTheExistingDetailLink() {
        val manager = ApplicationProvider.getApplicationContext<Application>().packageManager
        fun resolves(intent: Intent) = manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == "com.example.MainActivity" }
        for (mime in listOf("text/plain", "application/epub+zip", "application/pdf",
            "application/vnd.comicbook+zip", "application/vnd.ciallo.backup")) {
            assertTrue(resolves(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://wechat/1"), mime)))
            assertTrue(resolves(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///sdcard/book"), mime)
                .addCategory(Intent.CATEGORY_BROWSABLE)))
            assertTrue(resolves(Intent(Intent.ACTION_SEND).setType(mime)))
            assertTrue(resolves(Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)))
        }
        assertTrue(resolves(Intent(Intent.ACTION_VIEW, Uri.parse("ciallo://detail/work"))))
    }

    @Test fun stageOwnsACompleteCopyAndProducesAStableContentIdentity() = runBlocking {
        val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
        val original = temp.newFile("奥术神座.txt").apply { writeText("这是一段正文。") }
        val staging = File(temp.newFolder("private"), "cache/incoming")
        val first = IncomingIntentRouter.stage(resolver, staging, Uri.fromFile(original), "text/plain")
        val second = IncomingIntentRouter.stage(resolver, staging, Uri.fromFile(original), "application/octet-stream")
        original.delete()
        assertEquals("这是一段正文。", first.file.readText())
        assertEquals(first.digest, second.digest)
        assertEquals("奥术神座.txt", first.name)
        assertFalse(first.backup)
    }

    @Test fun aReshareFindsAnExistingShelfBookByItsOriginalBytes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val staging = File(app.cacheDir, "incoming-books")
        val original = temp.newFile("first.txt").apply { writeText("第一章 正文\n这是已经在书架上的书。") }
        val renamed = temp.newFile("renamed.txt").apply { writeBytes(original.readBytes()) }
        val newBytes = temp.newFolder("other").resolve("first.txt").apply { writeText("这是同名但不同内容的书。") }
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        val repository = BookRepository(app, db.bookDao(), db)
        try {
            val existing = repository.importBookFromUri(Uri.fromFile(original), original.name).getOrThrow()
            suspend fun import(file: File): Pair<Book, Boolean> {
                val staged = IncomingIntentRouter.stage(app.contentResolver, staging, Uri.fromFile(file), "text/plain")
                try {
                    var duplicate = false
                    val book = repository.importBookFromUri(Uri.fromFile(staged.file), staged.name, externalDigest = staged.digest,
                        onExisting = { duplicate = true }).getOrThrow()
                    return book to duplicate
                } finally {
                    staged.file.delete()
                }
            }
            assertEquals(existing.id, import(renamed).also { assertTrue(it.second) }.first.id)
            val (added, duplicate) = import(newBytes)
            assertFalse(duplicate)
            assertNotEquals(existing.id, added.id)
            assertTrue(File(requireNotNull(Uri.parse(added.filePath).path)).isFile)
            assertEquals(added.id, import(newBytes).also { assertTrue(it.second) }.first.id)
            assertEquals(2, db.bookDao().getBooksCount())
        } finally {
            db.close()
        }
    }

    @Test fun recognizesPdfBytesWhenTheProviderGivesAGenericNameOrTextMime() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val staging = File(temp.newFolder("private"), "cache/incoming")
        for (name in listOf("123456", "扫描版.txt", "扫描版.ZIP")) {
            val file = temp.newFile(name).apply { writeText("%PDF-1.5\n") }
            val uri = Uri.fromFile(file)
            val mime = if (name.endsWith(".txt")) "text/plain" else "application/octet-stream"
            val staged = IncomingIntentRouter.stage(app.contentResolver, staging, uri, mime)
            assertEquals("${name.substringBeforeLast('.')}.pdf", staged.name)
            assertEquals("pdf", recognizeBookMarkup(app, uri, name))
            assertArrayEquals(file.readBytes(), staged.file.readBytes())
        }
    }

    private fun zip(name: String, vararg entries: Pair<String, String>): File = temp.newFile(name).also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (entry, value) ->
                zip.putNextEntry(ZipEntry(entry))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
