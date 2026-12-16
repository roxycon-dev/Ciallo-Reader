package com.example.ui.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.epubFixtureUri
import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.Book
import com.example.data.Chapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun File.artworkPng(color: Int): File {
    parentFile!!.mkdirs()
    val image = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
    image.eraseColor(color)
    outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    image.recycle()
    return this
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BookArtworkTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val root get() = context.filesDir
    private lateinit var db: AppDatabase
    private val dao get() = db.bookDao()
    @Before fun setUp() { db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build() }
    @After fun tearDown() { db.close() }

    @Test fun listeningUsesLocalOverrideOnlyWhilePublicationAllowsIt() {
        val b = Book(101, "listening", filePath = "source", coverUri = "old",
            customCoverUri = "custom", isCoverValid = true)
        val identity = com.example.ui.reader.ListeningIdentity("local:101", b.title, null)
        fun target(privacy: Boolean) = com.example.ui.reader.visibleListeningTarget(
            identity, listOf(b), null, privacy, false, false,
        )
        assertEquals("custom", target(false)?.cover)
        assertNull(target(true))
    }

    @Test fun extractedImagesStayWithTheirBookAndTextOnlyHasNoEntry() = runBlocking {
        for ((i, folder) in listOf("epub", "mobi", "docx", "fb2").withIndex()) {
            val book = Book(id = 110 + i, title = folder, filePath = File(root, "imports/text.$folder").path)
            dao.insertBook(book)
            assertFalse(hasBookArtwork(context, book, dao))
            val file = File(root, "${folder}_images/${book.id}/a.png").artworkPng(Color.MAGENTA)
            assertTrue(hasBookArtwork(context, book, dao))
            // A token and the extracted file may use different spellings of the same path.
            val fileUrl = android.net.Uri.fromFile(file)
            dao.insertChapters(listOf(Chapter(bookId = book.id, chapterOrder = 0, title = "chapter",
                content = "[IMG:$fileUrl|64|96][IMG:" + file.absolutePath + "|64|96]")))
            assertNull(artworkSource(root, book.copy(id = book.id + 1), file.path))
            assertNull(artworkSource(root, book.copy(id = 0), file.path))
            assertFalse(hasBookArtwork(context, book.copy(category = "changed"), dao))
            val entry = loadBookArtwork(context, book, dao = dao).single()
            assertEquals(Color.MAGENTA, CustomCoverEngine.load(context, entry.source)!!.getPixel(0, 0))
        }
    }

    @Test fun epubWithoutExtractedFilesOpensRepeatableStreamAndRejectsForeignArchive() = runBlocking {
        val file = File(root, "restored_123/files/imports/book x.epub")
        file.parentFile!!.mkdirs()
        val png = File(context.cacheDir, "image.png").artworkPng(Color.BLUE)
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("OEBPS/cover.png"))
            it.write(png.readBytes())
            it.closeEntry()
        }
        val book = Book(id = 117, title = "epub", filePath = epubFixtureUri(file).toString())
        val ref = "epzip:${book.filePath}!OEBPS/cover.png"
        dao.insertBook(book)
        dao.insertChapters(listOf(Chapter(bookId = book.id, chapterOrder = 0, title = "a",
            content = "[IMG:$ref|64|96][IMG:$ref|64|96]")))
        val entry = loadBookArtwork(context, book, dao = dao).single()
        repeat(2) { assertEquals(Color.BLUE, CustomCoverEngine.load(context, entry.source)!!.getPixel(0, 0)) }
        assertNull(artworkSource(root, book.copy(filePath = "other"), ref))
        assertNull(artworkSource(root, book, "epzip:${book.filePath}!../not-a-page.png"))
        assertNull(artworkSource(root, book, png.path))
    }

    @Test fun receivedArchiveUsesOnlyItsOwnBookAndIsolatedInlineImages() = runBlocking {
        val stage = File(root, "received_00112233/files")
        val file = File(stage, "inline/mobi_images/175/page.png").artworkPng(Color.YELLOW)
        val b = Book(175, "mobi", filePath = File(stage, "received_abc/files/imports/novel.mobi").path)
        val old = File(root, "mobi_images/175/page.png").artworkPng(Color.RED)
        val other = File(root, "received_11223344/files/inline/mobi_images/175/page.png").artworkPng(Color.BLUE)
        dao.insertBook(b)
        assertNull(artworkSource(root, b, old.path))
        assertNull(artworkSource(root, b, other.path))
        assertNotNull(artworkSource(root, b, file.path))
        val art = loadBookArtwork(context, b, dao = dao).single()
        assertEquals(Color.YELLOW, CustomCoverEngine.load(context, art.source)!!.getPixel(0, 0))
        val page = File(stage, "comics_aaa/page.png").artworkPng(Color.BLUE)
        assertNotNull(artworkSource(root, b.copy(contentType = "COMIC", filePath = page.parent!!), page.path))
    }

    @Test fun legacyDocxSharedImageIsNeverUsedAsCover() = runBlocking {
        val archive = File(root, "imports/book.docx")
        archive.parentFile!!.mkdirs()
        val own = File(context.cacheDir, "own.png").artworkPng(Color.GREEN)
        val shared = File(root, "docx_images/0/image1.png").artworkPng(Color.RED)
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("word/media/image1.png"))
            it.write(own.readBytes())
            it.closeEntry()
        }
        val b = Book(177, "docx", filePath = epubFixtureUri(archive).toString())
        val source = artworkSource(root, b, shared.path)!!
        assertEquals(Color.GREEN, CustomCoverEngine.load(context, source)!!.getPixel(0, 0))
        assertNull(artworkSource(root, b.copy(filePath = "missing"), shared.path))
    }

    @Test fun importingTwoDocumentsWithSameMediaNameDoesNotOverwriteFirstBook() = runBlocking {
        val imported = listOf(Color.RED, Color.GREEN).mapIndexed { i, color ->
            val archive = File(root, "imports/doc$i.docx")
            archive.parentFile!!.mkdirs()
            val own = File(context.cacheDir, "own$i.png").artworkPng(color)
            ZipOutputStream(archive.outputStream()).use { zip ->
                fun entry(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                entry("word/document.xml", """<w:document><w:body><w:p><w:r><w:t>Book$i</w:t>
                    <w:drawing><a:blip r:embed="rId1"/></w:drawing></w:r></w:p></w:body></w:document>""".toByteArray())
                entry("word/_rels/document.xml.rels",
                    """<Relationships><Relationship Id="rId1" Target="media/image1.png"/></Relationships>""".toByteArray())
                entry("word/media/image1.png", own.readBytes())
            }
            com.example.data.DocxParser.importDocx(context, epubFixtureUri(archive), archive.name, dao).getOrThrow()
        }
        for ((i, b) in imported.withIndex()) {
            val markers = dao.searchChapters(b.id, "[IMG:")
            assertTrue(markers.single().content.replace(File.separatorChar, '/').contains("/docx_images/${b.id}/image1.png"))
            assertEquals(if (i == 0) Color.RED else Color.GREEN,
                CustomCoverEngine.load(context, loadBookArtwork(context, b, dao = dao).single().source)!!.getPixel(0, 0))
        }
    }

    @Test fun comicPageOrderAndOwnershipSurviveBatchBoundaryAndRestore() = runBlocking {
        val dir = File(root, "restored_abc/files/comics_inline")
        val b = Book(118, "comic", filePath = dir.path, contentType = "COMIC")
        val foreign = File(root, "comics_hidden/page.png").artworkPng(Color.RED)
        dao.insertBook(b)
        dao.insertChapters((0..19).map {
            Chapter(bookId = b.id, chapterOrder = it, title = "page",
                content = if (it == 2) foreign.path else File(dir, "${50 - it}.png").artworkPng(Color.GREEN).path)
        })
        assertNull(artworkSource(root, b, foreign.path))
        assertEquals((1..20).filter { it != 3 }, loadBookArtwork(context, b, dao = dao).map { it.number })
    }
}
