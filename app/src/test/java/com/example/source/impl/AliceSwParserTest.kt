package com.example.source.impl

import com.example.source.SourceException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 爱丽丝书屋 2026-11 新站解析回归：JSON 接口优先、页面 HTML 兜底，全部用真实页面
 * 快照（正文已由发布流程脱敏成占位段落）。站点改版时这些用例先红。
 */
@RunWith(RobolectricTestRunner::class)
class AliceSwParserTest {

    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/alicesw-net/$name")) { "缺少测试资源 $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private val base = "https://alicesw1.homes"

    private fun chapterJson(content: String): JSONObject = JSONObject()
        .put("data", JSONObject().put("can_read", true).put("content", content))

    @Test
    fun `search api json parses items`() {
        val books = AliceSwParser.searchFromApi(JSONObject(resource("api_search.json")), "alicesw", base)
        assertEquals(3, books.size)
        val first = books.first()
        assertEquals("7361", first.id)
        assertEquals("骑士王子恋爱冒险", first.title)
        assertEquals("Akuma_Maiden", first.author)
        assertEquals("已完结", first.novelInfo?.status)
        assertEquals("4.9万", first.novelInfo?.wordCount)
        assertTrue(first.novelInfo?.tags.orEmpty().contains("后宫"))
        assertNotNull(first.description)
    }

    @Test
    fun `book detail api json parses with category and bookNo`() {
        val book = AliceSwParser.detailFromApi(JSONObject(resource("api_book_7361.json")), "alicesw", base)
        assertEquals("7361", book.id)
        assertEquals("骑士王子恋爱冒险", book.title)
        assertEquals("搬运机器人", book.author)
        assertEquals("反差", book.novelInfo?.category)
        assertEquals(8, book.novelInfo?.chapterCount)
        assertEquals("已完结", book.novelInfo?.status)
        assertEquals("512134", AliceSwParser.bookNoFor("7361"))
    }

    @Test
    fun `chapters api json keeps reading order`() {
        val chapters = AliceSwParser.chaptersFromApi(JSONObject(resource("api_chapters_7361.json")), "alicesw")
        assertEquals(8, chapters.size)
        assertEquals("99187399", chapters.first().id)
        assertTrue(chapters.first().title.contains("序章"))
        assertEquals("27116718", chapters[2].id)
        assertEquals(3f, chapters[2].order)
    }

    @Test
    fun `chapter content api json splits paragraphs`() {
        val text = AliceSwParser.chapterTextFromApi(JSONObject(resource("api_chapter_99187399.json")))
        val paragraphs = text.split("\n\n").filter { it.isNotBlank() }
        assertTrue("应解析出多段正文：$paragraphs", paragraphs.size >= 2)
        assertTrue(text.contains("示例正文第1段。"))
        assertTrue(paragraphs.all { it.isNotBlank() })
    }

    @Test
    fun `chapter content api json parses html tags and removes active content`() {
        val content = """
            <p>第一段<br>第二行</p>
            <div>第三段</div>
            <script>alert("x")</script>
            <style>.chapter { color: red; }</style>
        """.trimIndent()
        val text = AliceSwParser.chapterTextFromApi(chapterJson(content))
        assertEquals("第一段\n\n第二行\n\n第三段", text)
    }

    @Test
    fun `chapter content api json decodes at most two entity layers`() {
        val content = "&lt;p&gt;单层实体&lt;/p&gt;&lt;br&gt;&amp;lt;p&amp;gt;双层实体&amp;lt;/p&amp;gt;"
        val text = AliceSwParser.chapterTextFromApi(chapterJson(content))
        assertEquals("单层实体\n\n双层实体", text)
    }

    @Test
    fun `chapter content api json preserves ordinary ampersands and comparisons`() {
        val content = "AT&amp;T 1 < 2\n普通 &amp;lt; 与 &unknown;"
        val text = AliceSwParser.chapterTextFromApi(chapterJson(content))
        assertEquals("AT&T 1 < 2\n\n普通 < 与 &unknown;", text)
    }

    @Test
    fun `read page html parses real paragraph and br semantics`() {
        val html = """
            <div class="ChapterContent_content">
                <p>第一段<br>第二行</p>
                <p>第三段</p>
                <script>alert("x")</script>
                <style>.chapter { color: red; }</style>
            </div>
        """.trimIndent()
        val text = AliceSwParser.chapterTextFromHtml(html)
        assertEquals("第一段\n\n第二行\n\n第三段", text)
    }

    @Test
    fun `categories api json maps id to name`() {
        val categories = AliceSwParser.categoriesFromApi(JSONObject(resource("api_categories.json")))
        assertTrue("分类数应充足：${categories.size}", categories.size >= 25)
        assertTrue(categories.contains(5 to "反差"))
    }

    @Test
    fun `search html page parses book feature cards`() {
        val books = AliceSwParser.booksFromHtml(resource("search_q.html"), "alicesw", base)
        assertTrue("应解析出整页卡片：${books.size}", books.size >= 15)
        val first = books.first()
        // 卡片链接是公开书号，但详情/目录接口只认内部 id；解析时用页面内嵌数据换回内部 id。
        assertEquals("7361", first.id)
        assertEquals("512134", AliceSwParser.bookNoFor("7361"))
        assertEquals("骑士王子恋爱冒险", first.title)
        assertEquals("Akuma_Maiden", first.author)
        assertEquals("已完结", first.novelInfo?.status)
        assertEquals("4.9万", first.novelInfo?.wordCount)
        assertTrue(first.novelInfo?.tags.orEmpty().contains("中国语"))
    }

    @Test
    fun `book page html parses toc rows`() {
        val chapters = AliceSwParser.chaptersFromHtml(resource("book_512134.html"), "alicesw")
        assertEquals(8, chapters.size)
        assertEquals("99187399", chapters.first().id)
        assertTrue(chapters.first().title.contains("序章"))
    }

    @Test
    fun `read page html extracts indented paragraphs`() {
        val text = AliceSwParser.chapterTextFromHtml(resource("read_99187399.html"))
        assertTrue(text.contains("示例正文第1段。"))
        assertTrue(text.split("\n\n").size >= 2)
    }

    @Test
    fun `reader ticket proof matches site client signature`() {
        assertEquals(
            "9a5d55cdf4435504",
            AliceSwParser.readerTicketProof("web-reader-1", 1797526910L, "36ce7907a2ad716a")
        )
    }

    @Test
    fun `chapter content encoded payload decodes with reader ticket`() {
        val json = JSONObject().put(
            "data",
            JSONObject()
                .put("can_read", true)
                .put("content", "")
                .put("content_encoded", "ho7ISzbsEbCpFf/2V6Wb5BMpW5GAsBKG7G6KO0/aBw9E1HiYcQDFrp/0NZXFyZLkJiS5rsK6PppSkD9iOw==")
                .put("content_nonce", "00112233445566778899aabbccddeeff")
        )
        val text = AliceSwParser.chapterTextFromApi(json, "v1.1800000000.1800001200.test.abc")
        assertEquals("第一段。\n\n第二段内容。\n\n第三段 & 结尾", text)
    }

    @Test
    fun `encoded chapter without reader token is rejected`() {
        val json = JSONObject().put(
            "data",
            JSONObject()
                .put("can_read", true)
                .put("content", "")
                .put("content_encoded", "aGVsbG8=")
                .put("content_nonce", "00")
        )
        val error = runCatching { AliceSwParser.chapterTextFromApi(json) }.exceptionOrNull()
        assertTrue(error is SourceException.ParseError)
    }

    @Test
    fun `embedded rsc ids map public book number to internal id`() {
        val ids = AliceSwParser.bookIdsFromHtml(resource("search_q.html"))
        assertEquals("7361", ids["512134"])
        assertEquals("7361", AliceSwParser.internalIdFromHtml(resource("book_512134.html"), "512134"))
    }

    @Test
    fun `book id must be digits`() {
        assertTrue(AliceSwParser.isBookId("512134"))
        assertTrue(!AliceSwParser.isBookId("book/512134"))
    }
}
