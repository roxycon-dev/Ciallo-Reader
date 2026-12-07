package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.ComicChapter
import com.example.source.ComicSource
import com.example.source.LoginCredential
import com.example.source.SearchBook
import com.example.source.SourceCapabilities
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.isNovelSource
import com.example.source.WholeBookNovelSources
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.Charset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CopyMangaNovelSourceTest {
    @Test fun `source is registered as an online novel source`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = CopyMangaNovelSource(context)
        assertEquals("copymanga_novel", source.id)
        assertEquals("拷贝漫画·轻小说", source.name)
        assertTrue(source.capabilities.supportOnlineText)
        assertFalse(source.capabilities.supportComic)
        assertTrue(source.capabilities.supportDownload)
        assertTrue(source.capabilities.supportEbook)
        assertTrue(source.isNovelSource)
        assertTrue(WholeBookNovelSources.contains(source.id))
    }

    @Test fun `whole book download returns local EPUB marker`() = runBlocking {
        val source = CopyMangaNovelSource(ApplicationProvider.getApplicationContext())
        val info = (source.getDownloadInfo("sample-book") as SourceResult.Success).data
        assertEquals("epub", info.format)
        assertEquals("sample-book.epub", info.fileName)
        assertTrue(info.url.endsWith("#${CopyMangaNovelSource.EPUB_MARKER}"))
        assertTrue(info.url.contains("/ciallo-epub/sample-book"))
    }

    @Test fun `default chapter content protocol keeps text-only sources compatible`() = runBlocking {
        val source = object : ComicSource {
            override val id = "text_fixture"
            override val name = "text"
            override val capabilities = SourceCapabilities(supportOnlineText = true)
            override suspend fun search(keyword: String) = SourceResult.Success(emptyList<SearchBook>())
            override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<ComicChapter>())
            override suspend fun getChapterImages(chapterId: String) = SourceResult.Success(emptyList<String>())
            override suspend fun getChapterText(chapterId: String) = SourceResult.Success("第一段\n第二段")
            override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.ParseError("online"))
            override suspend fun login(credential: LoginCredential) = SourceResult.Success(true)
            override suspend fun logout() = Unit
            override suspend fun isLoggedIn() = false
        }
        val content = (source.getChapterContent("chapter") as SourceResult.Success).data
        assertEquals("第一段\n第二段", content.text)
        assertEquals(listOf("第一段", "第二段"), content.blocks.map { it.text })
        assertTrue(content.blocks.all { it.imageUrl == null })
    }

    @Test fun `chapter ids encode book and volume with double colon`() {
        assertEquals("book::volume", CopyMangaNovelSource.chapterId("book", "volume"))
        assertEquals("book" to "volume", CopyMangaNovelSource.parseChapterId("book::volume"))
        assertThrows(SourceException.ParseError::class.java) {
            CopyMangaNovelSource.parseChapterId("book/volume")
        }
    }

    @Test fun `decodes GB18030 bytes and numeric entities`() {
        val bytes = "中文&#25968;&#x5B57;".toByteArray(Charset.forName("GB18030"))
        val decoded = CopyMangaNovelParser.decodeText(bytes, "gbk")
        assertEquals("中文数字", CopyMangaNovelParser.decodeReferences(decoded))
    }

    @Test fun `normalizes numeric and named layout references in TXT`() {
        val volume = CopyMangaVolume("v1", "第一卷", "", "utf-8", false, emptyList())
        val content = CopyMangaNovelParser.content("第一段&#60;br&#62;第二段&lt;p&gt;第三段&lt;/p&gt;", volume)
        assertEquals("第一段\n第二段\n第三段", content.text)
    }

    @Test fun `decodes UTF8 BOM without leaving a marker`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "正文".toByteArray()
        assertEquals("正文", CopyMangaNovelParser.decodeText(bytes, "utf-8"))
    }

    @Test fun `preserves contents line ranges and image order`() {
        val volume = CopyMangaVolume(
            volumeId = "v1",
            volumeName = "第一卷",
            txtUrl = "https://example.com/v1.txt",
            encoding = "utf-8",
            locked = false,
            entries = listOf(
                CopyMangaVolumeEntry("开头", 1, "", 0, 2),
                CopyMangaVolumeEntry("插图", 2, "https://example.com/1.jpg", -1, -1),
                CopyMangaVolumeEntry("结尾", 1, "", 2, 4),
            ),
        )
        val content = CopyMangaNovelParser.content("第一行\n第二行\n第三行\n第四行", volume)
        assertEquals(
            listOf("开头", "第一行", "第二行", "插图", "https://example.com/1.jpg", "结尾", "第三行", "第四行"),
            content.blocks.map { it.imageUrl ?: it.text },
        )
        assertTrue(content.blocks.first { it.imageUrl != null }.imageUrl!!.endsWith("1.jpg"))
        assertFalse(content.text.contains("https://"))
    }

    @Test fun `node router remembers success and cools failed nodes`() {
        var now = 1_000L
        var saved: String? = null
        val router = CopyMangaNodeRouter(
            now = { now },
            loadPreferred = { null },
            savePreferred = { saved = it },
        )
        router.markFailed("api.copy202601.com")
        assertFalse(router.orderedCandidates().contains("api.copy202601.com"))
        router.markHealthy("api.2026copy.com")
        assertEquals("api.2026copy.com", router.orderedCandidates().first())
        assertEquals("api.2026copy.com", saved)
        now += 5 * 60 * 1000L + 1
        assertTrue(router.orderedCandidates().contains("api.copy202601.com"))
        assertFalse(CopyMangaNovelSourceApi.HOSTS.contains("api.copymanga.tv"))
        assertEquals(5, CopyMangaNovelSourceApi.HOSTS.size)
    }

    @Test fun `volume parser reads contents and encoding`() {
        val results = JSONObject()
            .put("is_lock", false)
            .put(
                "volume",
                JSONObject().put("id", "v1").put("name", "第一卷").put("txt_addr", "https://example.com/v1.txt")
                    .put("txt_encoding", "gbk")
                    .put("contents", JSONArray().put(JSONObject().put("name", "正文").put("content_type", 1)
                        .put("start_lines", 0).put("end_lines", 1))),
            )
        val volume = CopyMangaNovelParser.volume(results, "book", "fallback")
        assertEquals("v1", volume.volumeId)
        assertEquals("gbk", volume.encoding)
        assertEquals(0, volume.entries.single().startLines)
        assertEquals(1, volume.entries.single().endLines)
    }
}
