package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceBodyNormalizer
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceBodyBoundaryTest {
    @Test
    fun normalizesEscapedLayoutWithoutInterpretingOrdinarySymbols() {
        val escaped = "&amp;lt;p&amp;gt;第一段&amp;lt;/p&amp;gt;&amp;lt;p&amp;gt;第二段&amp;lt;/p&amp;gt;"
        assertEquals("<p>第一段</p><p>第二段</p>", SourceBodyNormalizer.decodeBodyEntities(escaped))
        assertEquals("第一段\n\n第二段", SourceBodyNormalizer.normalizeBlock(escaped))
        assertEquals("1 < 2 & A & B", SourceBodyNormalizer.normalizeBlock("1 < 2 & A &amp; B"))
        assertEquals("正文", SourceBodyNormalizer.normalizeBlock("&lt;script&gt;获取内容失败&lt;/script&gt;正文"))
    }

    @Test
    fun preservesPreformattedAndCodeMarkupLiterals() {
        val html = "<pre>  first\n&lt;p&gt;literal&lt;/p&gt;\n</pre><p>after</p><code>A &amp; B</code>"
        assertEquals("  first\n<p>literal</p>\n\nafter\nA & B", SourceBodyNormalizer.normalizeBlock(html))
    }

    @Test
    fun fanqieDecodesDoubleEntitiesAndKeepsIllustrationOrder() {
        val content = "&amp;lt;p&amp;gt;第一段&amp;lt;/p&amp;gt;&amp;lt;img src=&amp;quot;https://example.com/a.png&amp;quot;&amp;gt;&amp;lt;p&amp;gt;第二段&amp;lt;/p&amp;gt;"
        val parts = FanqieGateway(OkHttpClient()).parseParts(JSONObject().put("code", 0).put("content", content))
        assertEquals("第一段", (parts[0] as NovelPart.Text).value)
        assertEquals("https://example.com/a.png", (parts[1] as NovelPart.Image).url)
        assertEquals("第二段", (parts[2] as NovelPart.Text).value)
    }

    @Test
    fun jsonContentDistinguishesTextAndMarkupRules() {
        val source = JsonBookSource(com.example.source.SourceConfig(
            id = "test", name = "test", search = com.example.source.SearchRule(url = "https://example.com")
        ))
        val raw = """{"content":"&amp;lt;p&amp;gt;第一段&amp;lt;br&amp;gt;第二段&amp;lt;/p&amp;gt;","text":"1 &lt; 2 &amp;amp; A &amp; B"}"""
        assertEquals(listOf("第一段\n第二段"), source.chapterParagraphs(raw, "$.content"))
        assertEquals(listOf("1 < 2 & A & B"), source.chapterParagraphs(raw, "$.text"))
        val html = """<div id="content"><p>第一段<br>第二段</p><script>bad()</script></div>"""
        assertEquals(listOf("第一段\n\n第二段"), source.chapterParagraphs(html, "#content@html"))
        assertEquals(listOf("1 < 2 & A & B"), source.chapterParagraphs("<p>1 &lt; 2 &amp;amp; A &amp; B</p>", "p@ownText"))
    }

    @Test
    fun xbookcnRemovesEscapedLayoutAndPreservesCode() {
        val text = XbookcnParser.chapterText("""<article class="reading-text"><p>&amp;lt;p&amp;gt;第一段&amp;lt;/p&amp;gt;</p><p>A &amp;amp; B</p></article>""")
        assertEquals("第一段\n\nA & B", text)
    }

    @Test
    fun autoNovelNormalizesEntitiesBeforeCaching() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = AutoNovelSource(context)
        val data = JSONObject().put("paragraphs", JSONArray("[\"A &amp;amp; B\"]"))
        data.put("sakuraParagraphs", JSONArray("[\"&amp;lt;p&amp;gt;第一段&amp;lt;br&amp;gt;第二段&amp;lt;/p&amp;gt;\"]"))
        assertEquals("第一段\n第二段", source.paragraphText(data))
        data.put("sakuraParagraphs", JSONArray("[\"1 &amp;lt; 2 &amp;amp; A &amp; B\"]"))
        assertEquals("1 < 2 & A & B", source.paragraphText(data))
    }
}
