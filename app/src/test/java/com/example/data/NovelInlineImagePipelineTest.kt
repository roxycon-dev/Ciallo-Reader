package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ui.reader.NovelInlineImages
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 小说内嵌图片全链路回归（epzip 零副本架构）：
 * 1) EPUB 导入时 <img> 提取为 epzip 零副本占位符（不落盘图片文件）；
 * 2) 旧书（无占位符章节）经 migrateInlineImagesIfNeeded 重解析后占位符恢复；
 * 3) 渲染层 NovelInlineImages.TOKEN_REGEX 与导入产出的引用格式兼容。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NovelInlineImagePipelineTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() = runBlocking<Unit> {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        context.getSharedPreferences("book_migration", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test fun shaftAnchorsAndMixedImageContainers() = runBlocking {
        val file = File(context.cacheDir, "shaft.epub")
        val data = "data:image/png;base64," + android.util.Base64.encodeToString(pngBytes, android.util.Base64.NO_WRAP)
        val entries = mapOf(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""",
            "OPS/book.opf" to """<package><manifest><item id="content" href="content.xhtml" media-type="application/xhtml+xml"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest><spine toc="ncx"><itemref idref="content"/></spine></package>""",
            "OPS/toc.ncx" to """<ncx><navMap><navPoint><navLabel><text>One</text></navLabel><content src="content.xhtml#ch1"/></navPoint><navPoint><navLabel><text>Two</text></navLabel><content src="content.xhtml#ch2"/></navPoint></navMap></ncx>""",
            "OPS/content.xhtml" to """<html><body><h2 id="ch1">One</h2><p>alpha</p><svg><image href="a+b?x=1"/></svg><object data="a+b"/><h2 id="ch2">Two</h2><p>beta</p><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 12"><rect width="10" height="12" fill="red"/></svg><picture><source srcset="a+b 1x"/><img src="a+b"/></picture><img src="$data"/><img src="$data"/><img src="data:image/png;base64,!!!"/></body></html>"""
        )
        java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, value) -> zip.putNextEntry(java.util.zip.ZipEntry(path)); zip.write(value.toByteArray()) }
            zip.putNextEntry(java.util.zip.ZipEntry("OPS/a+b"))
            zip.write(pngBytes)
        }
        val book = EpubParser.importEpub(context, epubFixtureUri(file), file.name, db.bookDao()).getOrThrow()
        val chapters = db.bookDao().getChaptersListForBook(book.id)
        assertEquals(listOf("One", "Two"), chapters.map { it.title })
        assertEquals(listOf(2, 4), chapters.map { NovelInlineImages.TOKEN_REGEX.findAll(it.content).count() })
        assertTrue("beta" !in chapters.first().content && "alpha" !in chapters.last().content)
    }

    @Test
    fun epubImportExtractsInlineImagesAsEpzipRefs() = runBlocking {
        val epubFile = File(context.cacheDir, "inline_img_test_${System.currentTimeMillis()}.epub")
        buildEpubWithImage(epubFile)

        val result = EpubParser.importEpub(
            context,
            epubFixtureUri(epubFile),
            epubFile.name,
            db.bookDao()
        )
        assertTrue("导入失败: ${result.exceptionOrNull()}", result.isSuccess)
        val book = result.getOrThrow()
        assertTrue("章节数异常", book.totalChapters >= 1)

        val chapters = db.bookDao().getChaptersListForBook(book.id)
        val withToken = chapters.firstOrNull { it.content.contains("[IMG:") }
        assertNotNull("章节正文未找到 [IMG: 占位符 —— 图片提取链路断裂", withToken)

        val m = withToken?.let { NovelInlineImages.TOKEN_REGEX.find(it.content) }
        assertNotNull("渲染层 TOKEN_REGEX 无法解析导入产出的占位符", m)
        val imgPath = m!!.groupValues[1]
        assertEquals(imgPath, com.example.ui.reader.illustrationPath(
            "epzip:file:///moved.epub!" + imgPath.substringAfter('!'), book.filePath))
        assertTrue(
            "EPUB 内图应为 epzip 零副本引用: $imgPath",
            imgPath.startsWith("epzip:") && imgPath.contains("pic.png")
        )
        assertEquals(
            "file:// 引用应能从 EPUB 原包读取图片字节",
            pngBytes.toList(),
            NovelInlineImages.NovelImageCache.readEpubImageBytes(imgPath)?.toList()
        )
        assertNotNull(
            "file:// 引用应能解码为阅读页位图",
            NovelInlineImages.NovelImageCache.decodeSampledFromEpub(imgPath)
        )

        // 零副本：不落盘图片文件（epub_images 目录应为空或不存在）
        val bookImageDir = File(context.filesDir, "epub_images/${book.id}")
        val copied = bookImageDir.listFiles()?.size ?: 0
        assertEquals("零副本方案不应落盘 EPUB 内图片", 0, copied)
    }

    @Test
    fun migrationRestoresImagesForLegacyBook() = runBlocking {
        // 先正常导入拿到 bookId 与解析结果
        val epubFile = File(context.cacheDir, "legacy_img_test_${System.currentTimeMillis()}.epub")
        buildEpubWithImage(epubFile)
        val imported = EpubParser.importEpub(
            context, epubFixtureUri(epubFile), epubFile.name, db.bookDao()
        ).getOrThrow()

        // 模拟旧版本导入的书：章节正文剥掉全部占位符（旧解析器丢弃 <img> 的结果）
        val legacyChapters = db.bookDao().getChaptersListForBook(imported.id).map {
            it.copy(id = 0, content = it.content.replace(Regex("\\[IMG:[^]]*]"), ""))
        }
        db.bookDao().deleteChaptersForBook(imported.id)
        db.bookDao().insertChapters(legacyChapters)
        db.bookDao().updateBook(imported.copy(totalChapters = legacyChapters.size))

        // 迁移前：无占位符
        assertTrue(
            "前置条件失败：旧章节不应含占位符",
            db.bookDao().searchChapters(imported.id, "[IMG:").isEmpty()
        )

        val repo = BookRepository(context, db.bookDao(), db)
        val migrated = repo.migrateInlineImagesIfNeeded(imported)
        assertNotNull("迁移未执行（返回 null）—— 检查嗅探/标记逻辑", migrated)

        val after = db.bookDao().searchChapters(imported.id, "[IMG:")
        assertTrue("迁移后仍未提取到图片占位符", after.isNotEmpty())
        val total = db.bookDao().getChaptersListForBook(imported.id).size
        assertTrue("迁移后章节数为 0", total > 0)
        // 零副本：迁移后引用为 epzip 形态
        assertTrue("迁移后引用应为 epzip 形态", after.first().content.contains("epzip:"))
    }
}

/** Robolectric runs on the host. Only strip a Windows drive if the result
 * actually resolves to the same file; don't silently read another drive. */
internal fun epubFixtureUri(file: File): android.net.Uri {
    val canonical = file.canonicalFile
    val uri = android.net.Uri.Builder().scheme("file").authority("").path(canonical.toURI().path).build()
    if (runCatching { File(requireNotNull(uri.path)).canonicalFile == canonical }.getOrDefault(false)) return uri
    require(File.separatorChar == '\\' && canonical.isAbsolute)
    val path = canonical.path.replace('\\', '/').substring(2)
    require(File(path).canonicalFile == canonical)
    return android.net.Uri.Builder().scheme("file").authority("").path(path).build()
}

    private val pngBytes: ByteArray get() {
        val bitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        return java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    /** 构造带一张内嵌图的最小 EPUB（mimetype + container + opf + xhtml + png）。 */
    internal fun buildEpubWithImage(dest: File, prefix: String = "", imageCount: Int = 1) {
        require(imageCount in 1..8)
        val names = (1..imageCount).map { if (it == 1) "pic" else "pic$it" }
        val tags = names.joinToString("") { """<img src="images/$it.png" alt="内嵌图"/>""" }
        val manifest = names.joinToString("\n") { """<item id="$it" href="images/$it.png" media-type="image/png"/>""" }
        val xhtml = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>ch1</title></head>
<body><p>${prefix}第一段文字，图片之前。</p>${tags}<p>第二段文字，图片之后。</p></body></html>"""
        val opf = """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>内嵌图测试书</dc:title><dc:creator>测试作者</dc:creator>
    <dc:identifier id="id">inline-img-test-uid</dc:identifier>
  </metadata>
  <manifest>
    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
    $manifest
  </manifest>
  <spine><itemref idref="ch1"/></spine>
</package>"""
        val container = """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""
        java.util.zip.ZipOutputStream(FileOutputStream(dest)).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("mimetype")); zip.write("application/epub+zip".toByteArray()); zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("META-INF/container.xml")); zip.write(container.toByteArray()); zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("OEBPS/content.opf")); zip.write(opf.toByteArray()); zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("OEBPS/ch1.xhtml")); zip.write(xhtml.toByteArray()); zip.closeEntry()
            names.forEach { name ->
                zip.putNextEntry(java.util.zip.ZipEntry("OEBPS/images/$name.png"))
                zip.write(pngBytes)
                zip.closeEntry()
            }
        }
    }
