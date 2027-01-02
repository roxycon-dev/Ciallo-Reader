package com.example.data

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.GZIPOutputStream
import java.util.zip.DeflaterOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LocalImportReliabilityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun archive(vararg entries: Pair<String, ByteArray>, charset: String = "UTF-8"): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer, charset(charset)).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun document(id: String, bytes: ByteArray): Uri = Uri.parse("content://provider/$id").also {
        shadowOf(app.contentResolver).registerInputStream(it, bytes.inputStream())
    }

    private fun withLibrary(test: suspend (BookRepository, BookDao) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            test(BookRepository(app, db.bookDao(), db), db.bookDao())
        } finally {
            db.close()
        }
    }

    @Test fun shelfRenamePreservesFileChaptersBookmarksAndProgress() = withLibrary { repo, dao ->
        val original = File(app.filesDir, "rename-test.txt").apply { writeText("Original chapter text") }
        try {
            val book = dao.insertBookWithChapters(
                Book(title = "乱码.txt", filePath = Uri.fromFile(original).toString(), currentChapterIndex = 1,
                    scrollOffset = 43, totalChapters = 2),
                listOf(
                    Chapter(bookId = 0, chapterOrder = 0, title = "Chapter 1", content = "Original text"),
                    Chapter(bookId = 0, chapterOrder = 1, title = "Chapter 2", content = "Continued text"),
                ),
            )
            dao.insertBookmark(Bookmark(bookId = book.id, chapterIndex = 1, scrollOffset = 43,
                title = "Chapter 2", snippet = "Continued text"))
            val before = checkNotNull(dao.getBookById(book.id))
            val chapters = dao.getChaptersListForBook(book.id)
            val bookmarks = dao.getBookmarksForBook(book.id).first()
            val epoch = ContentMutationGate.epoch
            repo.renameShelfBook(before, "  新书名  ", epoch)

            val renamed = checkNotNull(dao.getBookById(book.id))
            assertEquals(before.copy(title = "新书名"), renamed)
            assertEquals(chapters, dao.getChaptersListForBook(book.id))
            assertEquals(bookmarks, dao.getBookmarksForBook(book.id).first())
            assertEquals("Original chapter text", original.readText())
            assertTrue(runCatching { repo.renameShelfBook(before, "过期修改", epoch) }.exceptionOrNull() is CategoryDenied)
            assertEquals(renamed, dao.getBookById(book.id))
        } finally {
            original.delete()
        }
    }

    @Test fun shelfRenameRejectsInvalidHiddenStaleAndGroupedComicRequests() = withLibrary { repo, dao ->
        val id = dao.insertBook(Book(title = "现有书名", filePath = "file:///library/book.txt")).toInt()
        val book = checkNotNull(dao.getBookById(id))
        val epoch = ContentMutationGate.epoch
        for (name in listOf("  ", "书\u0000名", "书\n名", "书\u2028名")) {
            assertTrue(runCatching { repo.renameShelfBook(book, name, epoch) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { repo.renameShelfBook(book, "重置前", epoch + 1) }.exceptionOrNull() is CategoryDenied)
        val groupedId = dao.insertBook(Book(
            title = "漫画 · 第一话", filePath = "file:///library/comic", contentType = "COMIC",
            sourceId = "fixture", comicId = "series", comicWorkTitle = "漫画",
        )).toInt()
        val groupedComic = checkNotNull(dao.getBookById(groupedId))
        assertTrue(runCatching { repo.renameShelfBook(groupedComic, "不是整部漫画", epoch) }.exceptionOrNull() is CategoryDenied)
        repo.categoryGrants = { CoverAccess(false, emptySet(), false, hiddenBookIds = setOf(id)) }
        assertTrue(runCatching { repo.renameShelfBook(book, "隐藏书籍", epoch) }.exceptionOrNull() is CategoryDenied)
        assertEquals(book, dao.getBookById(id))
        assertEquals(groupedComic, dao.getBookById(groupedId))
    }

    @Test fun retriesStartAtZeroAndNeverReuseThePartialDigest() = runBlocking {
        val file = File(app.cacheDir, "retry.part")
        val expected = "完整文件".toByteArray()
        var opens = 0
        val digest = IncomingIntentRouter.copyDocument(file, 3) {
            when (++opens) {
                1 -> null
                2 -> object : InputStream() {
                    var first = true
                    override fun read(): Int = error("Use a buffer")
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (!first) throw IOException("provider disconnected")
                        first = false
                        return len
                    }
                }
                else -> expected.inputStream()
            }
        }
        assertEquals(3, opens)
        assertArrayEquals(expected, file.readBytes())
        assertEquals(MessageDigest.getInstance("SHA-256").digest(expected).joinToString("") { "%02x".format(it) }, digest)
        var cancelled = 0
        try {
            IncomingIntentRouter.copyDocument(file, 3) { cancelled++; throw CancellationException() }
            fail()
        } catch (_: CancellationException) {}
        assertEquals(1, cancelled)
    }

    @Test fun shortProviderReadIsRetriedEvenWhenThereIsNoIOException() = runBlocking {
        val file = File(app.cacheDir, "short.part")
        val bytes = "complete".toByteArray()
        var opens = 0
        IncomingIntentRouter.copyDocument(file, 3, bytes.size.toLong()) {
            if (++opens == 1) bytes.copyOf(2).inputStream() else bytes.inputStream()
        }
        assertEquals(2, opens)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun shelfSelectionRecognizesWrappedNamespacedEpubDespiteZipSuffixAndCase() = withLibrary { repo, dao ->
        val archive = archive(
            "wrapped/meta-inf/Container.xml" to """<c:container xmlns:c="urn:example"><c:rootfile full-path="OPS/book.opf"/></c:container>""".toByteArray(),
            "wrapped/OPS/Book.OPF" to """<opf:package xmlns:opf="urn:example"><opf:manifest><opf:item id="c" href="Text/a%20b.xhtml" media-type="application/xhtml+xml"/></opf:manifest><opf:spine><opf:itemref idref="c"/></opf:spine></opf:package>""".toByteArray(),
            "wrapped/OPS/text/A B.xhtml" to "<html><body><p>书中正文</p></body></html>".toByteArray(),
        )
        val book = repo.importBookFromUri(document("e", archive), "作品.zip").getOrThrow()
        assertFalse(book.isComic)
        assertTrue(book.filePath.endsWith(".epub"))
        assertTrue(dao.getChaptersListForBook(book.id).single().content.contains("书中正文"))
        val duplicate = repo.importBookFromUri(document("rename", archive), "不同名字.cbz").getOrThrow()
        assertEquals(book.id, duplicate.id)
        assertEquals(1, dao.getBooksCount())
    }

    @Test fun opaqueComicUsesImageBytesNaturalOrderAndOneOriginal() = withLibrary { repo, dao ->
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        val bytes = archive("卷/10" to png + 10.toByte(), "卷/2.dat" to png + 2.toByte(),
            "__MACOSX/1.jpg" to png, "metadata.opf" to "info".toByteArray(), charset = "GBK")
        val book = repo.importBookFromUri(document("c", bytes), "123.bin").getOrThrow()
        assertTrue(book.isComic)
        val chapters = dao.getChaptersListForBook(book.id)
        assertEquals(listOf(2, 10), chapters.map { File(it.content).readBytes().last().toInt() })
        assertArrayEquals(bytes, File(book.filePath, "original").listFiles()!!.single().readBytes())
        val again = repo.importBookFromUri(document("c2", bytes), "漫画.cbz").getOrThrow()
        assertEquals(book.id, again.id)
        assertEquals(1, dao.getBooksCount())
    }

    @Test fun brokenFileDoesNotPoisonNextAttemptOrDuplicateSuccessfulBooks() = withLibrary { repo, dao ->
        val names = (1..40).map { "书籍$it.txt" }
        suspend fun batch(broken: Boolean) = importBookBatch(names, {}) { name, report ->
            report(name)
            val bytes = if (broken && name == names[9]) byteArrayOf(80, 75, 3, 4)
                else "第一章 开始\n$name 的正文".toByteArray()
            repo.importBookFromUri(document(name, bytes), name).getOrThrow()
        }
        val first = batch(true)
        assertEquals(39, first.succeeded)
        assertEquals(1, first.failed)
        assertTrue(first.failures.single().contains(names[9]))
        assertEquals(0, batch(false).failed)
        assertEquals(40, dao.getBooksCount())
        assertEquals(40, File(app.filesDir, "imports").listFiles()!!.size)
        assertTrue(File(app.cacheDir, "incoming-books").listFiles().orEmpty().isEmpty())
    }

    @Test fun giantSingleLineBeginningLikeAHeadingIsNeverSwallowed() = withLibrary { repo, dao ->
        val text = "第一章 " + "书😀".repeat(150_000)
        val book = repo.importBookFromUri(document("long", text.toByteArray()), "长篇.txt").getOrThrow()
        val chapters = dao.getChaptersListForBook(book.id)
        assertEquals(text, chapters.joinToString("") { it.content })
        assertTrue(chapters.all { it.content.length <= MAX_CHAPTER_LENGTH && !it.content.last().isHighSurrogate() })
    }

    @Test fun lineReaderNormalizesCrLfAtBlockBoundariesAndDoesNotSplitPairs() {
        val line = "x".repeat(MAX_CHAPTER_LENGTH - 1) + "😀尾"
        val pieces = ("a".repeat(8191) + "\r\n" + line + "\r末行").reader().textFragments().toList()
        assertEquals(listOf(true, true, false, true), pieces.map { it.startsLine })
        assertEquals(line, pieces[1].text + pieces[2].text)
        assertFalse(pieces[1].text.last().isHighSurrogate())
        assertEquals("末行", pieces.last().text)
    }

    @Test fun failedComicRollsBackAndPreservesUnrelatedFiles() = withLibrary { repo, dao ->
        val bytes = archive("1.jpg" to byteArrayOf(1), "../outside.jpg" to byteArrayOf(2))
        repeat(2) {
            assertTrue(repo.importBookFromUri(document("bad", bytes), "comic.cbz").isFailure)
        }
        assertEquals(0, dao.getBooksCount())
        assertFalse(File(app.filesDir, "outside.jpg").exists())
        assertFalse(app.filesDir.listFiles().orEmpty().any { it.name.startsWith("comics_import_") })
    }

    @Test fun chapterZipKeepsNaturalOrderMixedEncodingAndOriginal() = withLibrary { repo, dao ->
        val bytes = archive(
            "卷/10.html" to "<p>第十份正文</p>".toByteArray(),
            "卷/2.txt" to "这是一篇完整的中文小说，里面有很多人物和故事。".toByteArray(charset("GB18030")),
            "卷/3.md" to "**Markdown** body".toByteArray(),
            "__MACOSX/01.txt" to "ignore".toByteArray()
        )
        val book = repo.importBookFromUri(document("mixed", bytes), "合集.zip").getOrThrow()
        val parts = dao.getChaptersListForBook(book.id)
        assertFalse(book.isComic)
        assertEquals(listOf("2", "3", "10"), parts.map { it.title })
        assertTrue(parts.first().content.contains("中文小说"))
        assertEquals("Markdown body", parts[1].content.trim())
        assertTrue(parts.last().content.contains("第十份正文"))
        assertArrayEquals(bytes, File(Uri.parse(book.filePath).path!!).readBytes())
    }

    @Test fun unwrapsSingleNovelAndDeduplicatesByUncompressedBytes() = withLibrary { repo, dao ->
        val raw = "第一章 开始\n真正的正文".toByteArray()
        val zip = archive("文件夹/书名.txt" to raw)
        val gzip = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(raw) } }.toByteArray()
        val a = repo.importBookFromUri(document("zip", zip), "书名.zip").getOrThrow()
        val b = repo.importBookFromUri(document("gz", gzip), "书名.txt.gz").getOrThrow()
        val c = repo.importBookFromUri(document("raw", raw), "书名.txt").getOrThrow()
        assertEquals(a.id, b.id)
        assertEquals(a.id, c.id)
        assertEquals("真正的正文", dao.getChaptersListForBook(a.id).single().content)
        assertTrue(File(app.cacheDir, "incoming-books").listFiles().orEmpty().isEmpty())
    }

    @Test fun zippedNamespacedFb2HonorsUtf16AndBookTitle() = withLibrary { repo, dao ->
        val xml = """<f:FictionBook xmlns:f="urn:example"><f:description><f:book-title>中文书</f:book-title></f:description>
            <f:body><f:section><f:title><f:p>第一节</f:p></f:title><f:p>嵌套正文</f:p></f:section></f:body></f:FictionBook>"""
        val bytes = archive("novel.fb2" to xml.toByteArray(Charsets.UTF_16))
        val book = repo.importBookFromUri(document("fb", bytes), "小说.fb2.zip").getOrThrow()
        assertEquals("中文书", book.title)
        assertTrue(dao.getChaptersListForBook(book.id).single().content.contains("嵌套正文"))
    }

    @Test fun openDocumentParagraphsExcludeStylesAndKeepSpacing() = withLibrary { repo, dao ->
        val xml = """<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:text="urn:text">
          <office:styles><text:p>忽略</text:p></office:styles>
          <office:body><office:text><text:h>第１章 开始</text:h><text:p>读者<text:s text:c="2"/><text:span>你好</text:span></text:p></office:text></office:body>
        </office:document-content>""".toByteArray()
        val zip = archive("mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(), "content.xml" to xml)
        for ((name, bytes) in listOf("a.bin" to zip, "b.fodt" to xml)) {
            val book = repo.importBookFromUri(document(name, bytes), name).getOrThrow()
            val part = dao.getChaptersListForBook(book.id).single()
            assertEquals("第１章 开始", part.title)
            assertEquals("读者  你好", part.content)
        }
    }

    @Test fun rtfRespectsCodePagesUnicodeAndHiddenGroupsAndRepairsOldPlaceholder() = withLibrary { repo, dao ->
        val raw = """{\rtf1\ansi\ansicpg936{\fonttbl{\f0 hidden;}}Chapter IV\par \'d6\'d0\'ce\'c4 \u20320?\u22909?{\*\unknown hidden}{\pict 1234}\line end}""".toByteArray()
        val original = File(app.filesDir, "old.rtf").apply { writeBytes(raw) }
        val old = dao.insertBookWithChapters(Book(title = "旧书", filePath = Uri.fromFile(original).toString(), totalChapters = 1),
            listOf(Chapter(bookId = 0, chapterOrder = 0, title = UNSUPPORTED_CHAPTER_TITLE, content = "")))
        val book = repo.importBookFromUri(document("doc", raw), "另存为.doc").getOrThrow()
        assertEquals(old.id, book.id)
        val chapter = dao.getChaptersListForBook(book.id).single()
        assertEquals("Chapter IV", chapter.title)
        assertEquals("中文 你好\nend", chapter.content)
    }

    @Test fun oldPalmDocRecordsWorkWithAndWithoutCompression() = withLibrary { repo, dao ->
        for (mode in 1..2) {
            val raw = "Chapter I\nPalm works".toByteArray()
            val encoded = if (mode == 1) raw else "Chapter I\nPalm".toByteArray() + (0x80 or 'w'.code).toByte() + "orks".toByteArray()
            val bytes = ByteBuffer.allocate(112 + encoded.size).apply {
                position(60); put("TEXtREAd".toByteArray())
                position(76); putShort(2); putInt(96); putInt(0); putInt(112); putInt(0)
                position(96); putShort(mode.toShort()); putShort(0); putInt(raw.size); putShort(1); putShort(4096); putInt(0)
                put(encoded)
            }.array()
            val book = repo.importBookFromUri(document("p$mode", bytes), "旧书$mode.prc").getOrThrow()
            assertEquals("Palm works", dao.getChaptersListForBook(book.id).single().content)
        }
    }

    @Test fun umdUsesOffsetsAcrossZlibBlocksAndRetainsMetadata() = withLibrary { repo, dao ->
        val a = "开头正文\u2029第二行".toByteArray(Charsets.UTF_16LE)
        val b = "结尾文字".toByteArray(Charsets.UTF_16LE)
        val out = ByteArrayOutputStream()
        fun little(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
        fun section(id: Int, bytes: ByteArray) {
            out.write(byteArrayOf(35, id.toByte(), 0, 0, (bytes.size + 5).toByte())); out.write(bytes)
        }
        fun block(key: Int, bytes: ByteArray) {
            out.write(36); out.write(little(key)); out.write(little(bytes.size + 9)); out.write(bytes)
        }
        fun deflate(bytes: ByteArray) = ByteArrayOutputStream().apply {
            DeflaterOutputStream(this).use { it.write(bytes) }
        }.toByteArray()
        out.write(little(0xde9a9b89.toInt()))
        section(1, byteArrayOf(1, 0, 0))
        section(2, "掌中书".toByteArray(Charsets.UTF_16LE))
        section(3, "佚名".toByteArray(Charsets.UTF_16LE))
        section(11, little(a.size + b.size))
        section(131, little(8)); block(8, little(0) + little(a.size))
        section(132, little(9)); block(9, byteArrayOf(2) + "始".toByteArray(Charsets.UTF_16LE) + 2.toByte() + "终".toByteArray(Charsets.UTF_16LE))
        block(10, deflate(a.copyOf(3))); block(11, deflate(a.copyOfRange(3, a.size) + b))
        section(12, little(out.size() + 9))
        val book = repo.importBookFromUri(document("umd", out.toByteArray()), "old.bin").getOrThrow()
        assertEquals("掌中书", book.title)
        assertEquals("佚名", book.author)
        val parts = dao.getChaptersListForBook(book.id)
        assertEquals(listOf("第1章 始", "第2章 终"), parts.map { it.title })
        assertEquals("开头正文\n第二行", parts[0].content)
        assertEquals("结尾文字", parts[1].content)
    }

    @Test fun orphanEpubHtmlIsRecoveredButEncryptedBooksStayBlocked() = withLibrary { repo, dao ->
        val chapters = arrayOf("OPS/ch10.html" to "<p>结尾</p>".toByteArray(), "OPS/ch2.xhtml" to "<p>开头</p>".toByteArray())
        val protected = archive(*chapters, "META-INF/encryption.xml" to """<encryption><EncryptionMethod Algorithm="protected"/></encryption>""".toByteArray())
        assertTrue(repo.importBookFromUri(document("drm", protected), "锁.epub").isFailure)
        val book = repo.importBookFromUri(document("epub", archive(*chapters)), "缺索引.epub").getOrThrow()
        assertEquals(listOf("开头", "结尾"), dao.getChaptersListForBook(book.id).map { it.content.trim() })
        assertEquals(1, dao.getBooksCount())
    }

    @Test fun unicodeWithoutBomAndMultilingualHeadingsAreReadable() = withLibrary { repo, dao ->
        for (encoding in listOf("UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE")) {
            val text = "第一章 开始\n这是一个很长的故事，我们从这里开始。\n第二話 继续\n这本书的最后一段文字。"
            val book = repo.importBookFromUri(document(encoding, text.toByteArray(charset(encoding))), encoding).getOrThrow()
            val parts = dao.getChaptersListForBook(book.id)
            assertEquals(encoding, listOf("第一章 开始", "第二話 继续"), parts.map { it.title })
            assertTrue(parts.first().content.contains("一个很长的故事"))
        }
    }

    @Test fun binaryWordUsesPieceOrderAndOmitsHiddenFieldInstructions() = withLibrary { repo, dao ->
        val body = "第一章 初见\r二〇〇三年的中文正文\u0013HYPERLINK secret\u0014链接\u0015\r"
        val data = ByteBuffer.allocate(19 * 512).order(ByteOrder.LITTLE_ENDIAN)
        data.putLong(0, 0xe11ab1a1e011cfd0UL.toLong())
        data.putShort(30, 9); data.putShort(32, 6)
        data.putInt(44, 1); data.putInt(48, 1); data.putInt(76, 0)
        for (id in 1..17) data.putInt(512 + id * 4, if (id in listOf(1, 9, 17)) -2 else id + 1)
        fun stream(offset: Int, name: String, start: Int) {
            val base = 1024 + offset
            data.position(base); data.put(name.toByteArray(Charsets.UTF_16LE))
            data.putShort(base + 64, (name.length * 2 + 2).toShort()); data.put(base + 66, 2)
            data.putInt(base + 116, start); data.putInt(base + 120, 4096)
        }
        stream(128, "WordDocument", 2); stream(256, "0Table", 10)
        val word = 1536
        val table = 5632
        data.putShort(word, 0xa5ec.toShort()); data.putShort(word + 2, 193)
        data.putInt(word + 76, body.length); data.putInt(word + 422, 21)
        data.position(word + 1024); data.put(body.toByteArray(Charsets.UTF_16LE))
        data.put(table, 2); data.putInt(table + 1, 16); data.putInt(table + 9, body.length)
        data.putInt(table + 15, 1024)
        val book = repo.importBookFromUri(document("doc", data.array()), "旧格式.doc").getOrThrow()
        val chapter = dao.getChaptersListForBook(book.id).single()
        assertEquals("第一章 初见", chapter.title)
        assertEquals("二〇〇三年的中文正文链接", chapter.content)
        data.putShort(word + 10, 256)
        assertTrue(repo.importBookFromUri(document("locked", data.array()), "protected.doc").isFailure)
    }

    @Test fun wrongSuffixRequiresTextEvidenceAndDamagedUtf8KeepsReadableChinese() = withLibrary { repo, dao ->
        val bytes = ("第十章 重逢\n" + "他们在那一年又见面了。".repeat(60)).toByteArray() + 0xff.toByte() +
            "这是一段有损坏字节的正文。".toByteArray()
        val book = repo.importBookFromUri(document("wrong", bytes), "小说.epub").getOrThrow()
        assertTrue(book.filePath.endsWith(".txt"))
        val chapter = dao.getChaptersListForBook(book.id).single()
        assertEquals("第十章 重逢", chapter.title)
        assertTrue(chapter.content.endsWith("这是一段有损坏字节的正文。"))
        assertTrue(repo.importBookFromUri(document("invalid", "not a zip".toByteArray()), "bad.epub").isFailure)
    }

    @Test fun rebuildTxtMovesProgressBookmarksAndTheRightRepeatedHighlight() = withLibrary { repo, dao ->
        val body = "相同文字\n下雨了😀\n相同文字"
        val raw = "001、开篇\n相同文字\n002、归来\n$body"
        val file = File(app.filesDir, "shelf.TXT").apply { writeText(raw.replace("\n", "\r\n")) }
        val start = raw.lastIndexOf("相同文字")
        val stored = NovelTextProjection(raw, true).run { legacyOffset(display(start)) }
        val book = dao.insertBookWithChapters(Book(title = "自定书名", filePath = Uri.fromFile(file).toString(),
            totalChapters = 1, scrollOffset = stored, customCoverUri = "cover", isFinished = true),
            listOf(Chapter(bookId = 0, chapterOrder = 0, title = "第 1 部分", content = raw)))
        val before = checkNotNull(dao.getBookById(book.id))
        dao.insertBookmark(Bookmark(bookId = book.id, chapterIndex = 0, title = "第 1 部分", snippet = "相同文字",
            scrollOffset = stored, rawOffset = start))
        dao.insertHighlight(Highlight(bookId = book.id, chapterIndex = 0, selectedText = "相同文字",
            note = "末尾", colorHex = "#334455", startOffset = start, endOffset = start + 4, markStyle = "underline"))
        val mark = dao.getBookmarksForBook(book.id).first().single()
        val high = dao.getHighlightsForBook(book.id).first().single()
        val target = body.lastIndexOf("相同文字")
        val offset = NovelTextProjection(body, true).run { legacyOffset(display(target)) }
        repeat(2) {
            val result = repo.rebuildTxtCatalog(before, ContentMutationGate.epoch)
            assertEquals(2, result.count)
            assertEquals(before.copy(totalChapters = 2, currentChapterIndex = 1, scrollOffset = offset), dao.getBookById(book.id))
            assertEquals(mark.copy(chapterIndex = 1, title = "002、归来", rawOffset = target, scrollOffset = offset),
                dao.getBookmarksForBook(book.id).first().single())
            assertEquals(high.copy(chapterIndex = 1, startOffset = target, endOffset = target + 4),
                dao.getHighlightsForBook(book.id).first().single())
        }
        assertEquals(raw.replace("\n", "\r\n"), file.readText())
    }

    @Test fun rebuildTxtMergesFalseHeadingAndContinuationWithoutMovingLegacyMarkToFirstMatch() = withLibrary { repo, dao ->
        val sentence = "第四章书的修士与在第三章书一样，仍需修炼观想图。"
        val tail = "山".repeat(MAX_CHAPTER_LENGTH) + "雨过天晴"
        val source = "第一章 开始\n雨过天晴\n$sentence\n$tail\n第二章 结束\n完"
        val file = File(app.filesDir, "split.txt").apply { writeText(source) }
        val book = dao.insertBookWithChapters(Book(title = "书", filePath = file.absolutePath,
            currentChapterIndex = 1, totalChapters = 4), listOf(
            Chapter(0, 0, 0, "第一章 开始", "雨过天晴"),
            Chapter(0, 0, 1, sentence, tail.dropLast(4)),
            Chapter(0, 0, 2, "$sentence (续)", "雨过天晴"),
            Chapter(0, 0, 3, "第二章 结束", "完"),
        ))
        dao.insertHighlight(Highlight(bookId = book.id, chapterIndex = 1, selectedText = "雨过天晴", note = "后一次"))
        val result = repo.rebuildTxtCatalog(book, ContentMutationGate.epoch)
        val chapters = ChapterMerger.buildLogicalChapters(dao.getChaptersListForBook(book.id)).chapters
        assertEquals(listOf("第一章 开始", "第二章 结束"), chapters.map { it.title })
        val text = chapters.first().content
        val highlight = dao.getHighlightsForBook(book.id).first().single()
        assertEquals(0, highlight.chapterIndex)
        assertEquals(text.lastIndexOf("雨过天晴"), highlight.startOffset)
        assertEquals(0, result.book.currentChapterIndex)
        assertEquals(text.indexOf("山"), result.raw)
    }

    @Test fun rebuildTxtRollsBackWhenSelectionWouldBecomeAHeadingOrSourceChanged() = withLibrary { repo, dao ->
        val raw = "第一章 开篇\n正文\n第二章 归来\n结尾"
        val file = File(app.filesDir, "fail.txt").apply { writeText(raw) }
        val book = dao.insertBookWithChapters(Book(title = "书", filePath = file.absolutePath, totalChapters = 1),
            listOf(Chapter(0, 0, 0, "第 1 部分", raw)))
        dao.insertBookmark(Bookmark(bookId = book.id, chapterIndex = 0, title = "旧", snippet = "结尾",
            scrollOffset = 0, rawOffset = raw.indexOf("结尾")))
        dao.insertHighlight(Highlight(bookId = book.id, chapterIndex = 0, selectedText = "正文\n第二章 归来", note = "笔记"))
        val old = dao.getChaptersListForBook(book.id)
        val marks = dao.getBookmarksForBook(book.id).first()
        val highlights = dao.getHighlightsForBook(book.id).first()
        val epoch = ContentMutationGate.epoch
        suspend fun rejected() {
            assertTrue(runCatching { repo.rebuildTxtCatalog(book, epoch) }.isFailure)
            assertEquals(old, dao.getChaptersListForBook(book.id))
            assertEquals(marks, dao.getBookmarksForBook(book.id).first())
            assertEquals(highlights, dao.getHighlightsForBook(book.id).first())
            assertEquals(epoch, ContentMutationGate.epoch)
        }
        rejected()
        file.writeText("第一章 开篇\n不同的内容")
        rejected()
        file.delete()
        rejected()
    }

    @Test fun rebuildTxtUsesScrollAnchorAndChecksPrivacyAndEpoch() = withLibrary { repo, dao ->
        val text = "第一章 开篇\n起风\n第二章 归来\n故事的结尾"
        val file = File(app.filesDir, "scroll.txt").apply { writeText(text) }
        val book = dao.insertBookWithChapters(Book(title = "书", filePath = file.absolutePath,
            totalChapters = 1, scrollOffset = 1200), listOf(Chapter(0, 0, 0, "第 1 部分", text)))
        val prefs = PreferencesManager(app).apply { pageTurnMode = 4 }
        val epoch = ContentMutationGate.epoch
        assertTrue(runCatching { repo.rebuildTxtCatalog(book, epoch) }.exceptionOrNull() is TxtPositionConflict)
        prefs.saveTxtScrollAnchor(book, 0, 1200, text.indexOf("结尾"), rebuilt = false)
        assertTrue(runCatching { repo.rebuildTxtCatalog(book, epoch + 1) }.exceptionOrNull() is CategoryDenied)
        repo.categoryGrants = { CoverAccess(false, emptySet(), false, hiddenBookIds = setOf(book.id)) }
        assertTrue(runCatching { repo.rebuildTxtCatalog(book, epoch) }.exceptionOrNull() is CategoryDenied)
        repo.categoryGrants = null
        val result = repo.rebuildTxtCatalog(book, epoch)
        assertEquals(1, result.book.currentChapterIndex)
        assertEquals(3, prefs.txtScrollAnchor(result.book, 1, rebuiltOnly = true))
        assertFalse(book.copy(contentType = "COMIC").isLocalTxt())
        assertFalse(book.copy(filePath = "file:///a.epub").isLocalTxt())
        assertTrue(book.copy(filePath = "content://provider/tree/dir/document/book%2ETXT#ciallo-library").isLocalTxt())
    }

    @Test fun txtChapterReferencesStayInTheBodyAcrossContinuationRows() = withLibrary { repo, dao ->
        val reference = "第四章书的修士与在第三章书一样，仍需修炼观想图。"
        val body = "他翻开书。\n　　$reference\n第一回见他，还是在山里。\n" + "风".repeat(MAX_CHAPTER_LENGTH + 8)
        val text = "第一章初见\n$body\n第二章 再见！\n雪停了。"
        val book = repo.importBookFromUri(document("issue25", text.toByteArray()), "小说.txt").getOrThrow()
        val rows = dao.getChaptersListForBook(book.id)
        val chapters = ChapterMerger.buildLogicalChapters(rows).chapters
        assertEquals(listOf("第一章初见", "第二章 再见！"), chapters.map { it.title })
        assertEquals(body, chapters.first().content)
        assertEquals("雪停了。", chapters.last().content)
    }

    @Test fun txtRecognizesDecoratedHeadingsWithoutSplittingNumberedLists() = withLibrary { repo, dao ->
        val headings = listOf("正文 第　１　章 山雨", "【第二章】归途", "003章 天亮了", "第四章风起，云涌", "第二卷第一章")
        val body = "行囊里有：\n1、衣物\n2、干粮\n第一部分的内容已经读完了。"
        val text = headings.joinToString("\r\n") { "$it\r\n$body" }
        val book = repo.importBookFromUri(document("decorated", text.toByteArray()), "书.txt").getOrThrow()
        val chapters = dao.getChaptersListForBook(book.id)
        assertEquals(headings, chapters.map { it.title })
        assertTrue(chapters.all { it.content == body })
    }

    @Test fun txtNumberedTitlesNeedAConsistentSequenceWithBodyText() = withLibrary { repo, dao ->
        val text = "序章\n起风了。\n001、山雨\n第四章书的修士与在第三章书一样，仍需修炼观想图\n" +
            "002、归途\n3.14 是圆周率的近似值。\n003、重逢\n完"
        val book = repo.importBookFromUri(document("numbered", text.toByteArray()), "数字.txt").getOrThrow()
        val chapters = dao.getChaptersListForBook(book.id)
        assertEquals(listOf("序章", "001、山雨", "002、归途", "003、重逢"), chapters.map { it.title })
        assertTrue(chapters[1].content.startsWith("第四章书"))
        assertTrue(chapters[2].content.startsWith("3.14"))
    }

    @Test fun txtWithOnlyProseAndAListDoesNotInventHeadings() = withLibrary { repo, dao ->
        val text = "行囊里有：\n1、衣物\n2、干粮\n第四章书的修士与在第三章书一样，仍需修炼观想图。\n7. 附录"
        val book = repo.importBookFromUri(document("list", text.toByteArray()), "清单.txt").getOrThrow()
        assertEquals(text, dao.getChaptersListForBook(book.id).single().content)
    }

    @Test fun txtNumberedHeadingsContinueBeyondTheEncodingSample() = withLibrary { repo, dao ->
        val titles = (1..507).map { it.toString().padStart(3, '0') + "　山雨" }
        val body = "雨落在窗台上。".repeat(160) + "\n第四章书的修士与在第三章书一样，仍需修炼观想图。"
        val bytes = titles.joinToString("\r\n") { "$it\r\n$body" }.toByteArray(charset("GB18030"))
        assertTrue(bytes.size > 1 shl 20)
        val book = repo.importBookFromUri(document("long-numbered", bytes), "长篇.txt").getOrThrow()
        assertEquals(titles, dao.getChaptersMetadataList(book.id).map { it.title })
        assertEquals(body, dao.getChaptersByOrders(book.id, listOf(titles.lastIndex)).single().content)
    }

    @Test fun headingDetectionContinuesAfterLongPreface() = withLibrary { repo, dao ->
        val text = "前面的文字\n".repeat(20_050) + "第１２章 归来\n再次相遇\n제3화 제목\n한국어 본문"
        val book = repo.importBookFromUri(document("preface", text.toByteArray()), "长序言.txt").getOrThrow()
        val last = dao.getChaptersListForBook(book.id).takeLast(2)
        assertEquals(listOf("第１２章 归来", "제3화 제목"), last.map { it.title })
        assertEquals("한국어 본문", last.last().content)
    }

    @Test fun batchReadsOnlyNewCandidatesAndKeepsEveryMembershipAfterReentry() = withLibrary { repo, dao ->
        repo.ensureDefaultCategory()
        val groups = setOf("A", "B").map { dao.insertCategory(CategoryEntity(name = it)).toInt() }.toSet()
        val rowsRead = mutableListOf<Int>()
        val traced = object : BookDao by dao {
            override suspend fun importCandidates(after: Int): List<ImportCandidate> =
                dao.importCandidates(after).also { rowsRead.add(it.size) }
        }
        val index = ImportIndex(traced, app.filesDir)
        val items = (1..50).toList()
        fun bytes(i: Int) = "第一章\n正文 ${i.toString().padStart(2, '0')}".toByteArray()
        val report = importBookBatch(items, {}) { i, _ ->
            repo.importSelection(document("batch$i", bytes(i)), "示例漫画-$i.txt", index,
                firstGroups = groups).getOrThrow()
        }
        assertEquals(50, report.succeeded)
        val same = repo.importSelection(document("again", bytes(5)), "renamed.txt", index,
            firstGroups = emptySet()).getOrThrow()
        assertEquals(groups, same.membershipIds)
        assertEquals(50, rowsRead.sum())
        repo.checkAndSeedDefaultBooks()
        val all = dao.getAllBooksSync()
        assertEquals(50, all.size)
        assertTrue(all.all { it.membershipIds == groups && File(Uri.parse(it.filePath).path!!).isFile })
        assertTrue(all.all { dao.getChaptersListForBook(it.id).isNotEmpty() })
    }

    @Test fun spilledDraftPreservesBodyAndRejectedPlacementLeavesNoFiles() = withLibrary { repo, dao ->
        repo.ensureDefaultCategory()
        val text = "正文内容".repeat(160_000)
        val book = repo.importBookFromUri(document("spill", text.toByteArray()), "volume.txt").getOrThrow()
        assertEquals(text, dao.getChaptersListForBook(book.id).joinToString("") { it.content })
        val imports = File(app.filesDir, "imports")
        val before = imports.listFiles()!!.toSet()
        val bad = repo.importBookFromUri(document("denied", "正文内容".toByteArray()), "denied.txt",
            firstGroups = setOf(9999))
        assertTrue(bad.isFailure)
        assertEquals(1, dao.getBooksCount())
        assertEquals(before, imports.listFiles()!!.toSet())
        assertTrue(app.cacheDir.listFiles().orEmpty().none { it.name.startsWith("draft-") })
    }

    @Test fun parallelPreparedBatchDeduplicatesIdenticalFilesAndCleansTempDirs() = withLibrary { repo, dao ->
        repo.ensureDefaultCategory()
        val sameBytes = "第一章\n完全相同的正文内容".toByteArray()
        val uniqueBytes = "第一章\n另一本不同的正文内容".toByteArray()
        val index = repo.newImportIndex()
        val items = listOf(
            document("dup_a", sameBytes) to "相同A.txt",
            document("dup_b", sameBytes) to "相同B.txt",
            document("uniq_c", uniqueBytes) to "不同C.txt",
        )
        val report = importPreparedBatch(
            items = items,
            onProgress = {},
            prepare = { (uri, name), reportName ->
                reportName(name)
                repo.prepareImport(uri, name, index)
            },
            commit = { prepared ->
                repo.commitPrepared(prepared, index).getOrThrow()
            },
        )
        assertEquals(3, report.succeeded)
        assertEquals(0, report.failed)
        assertEquals(2, dao.getBooksCount())
        assertTrue(app.cacheDir.listFiles().orEmpty().none { it.name.startsWith("draft-") })
        assertTrue(File(app.cacheDir, "incoming-books").listFiles().orEmpty().isEmpty())
    }
}
