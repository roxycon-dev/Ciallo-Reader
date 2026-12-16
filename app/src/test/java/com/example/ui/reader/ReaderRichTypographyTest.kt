package com.example.ui.reader

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import com.example.R
import com.example.data.BookTextStyle
import com.example.data.Highlight
import com.example.data.decodeBookSpans
import com.example.data.encodeBookSpans
import com.example.data.readBookHtml
import java.io.File
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReaderRichTypographyTest {
    @Test fun onlyTheFirstVisibleMatchingH1OrH2IsLiftedToTheChapterOpening() {
        val parsed = readBookHtml(
            """<html><body><div hidden>不显示</div><div><h1>第 <b>一</b> 章</h1>
                <p><strong>开篇</strong>正文</p><h2>第一章</h2></div></body></html>""",
            chapterTitle = "第一章",
        )
        assertEquals("开篇正文\n\n第一章", parsed.text)
        assertEquals(0, parsed.spans.first().start)
        assertEquals(2, parsed.spans.first().end)
        assertTrue(parsed.spans.last().style and BookTextStyle.Heading != 0)
        assertEquals("正文", readBookHtml("<h2>初秋</h2><p>正文</p>", chapterTitle = "初秋").text)
        assertTrue(readBookHtml("<h1>诗</h1><p>正文</p>", chapterTitle = "词").text.startsWith("诗"))
        assertTrue(readBookHtml("<h3>诗</h3><p>正文</p>", chapterTitle = "诗").text.startsWith("诗"))
        assertEquals("诗", readBookHtml("<h1>诗</h1>", chapterTitle = "诗").text)
        assertEquals(1, readBookHtml("<p align='right'>诗 </p><p>文</p>").spans.single().end)
        assertEquals("导言\n\n诗", readBookHtml("<p>导言</p><h1>诗</h1>", chapterTitle = "诗").text)
    }

    @Test fun inheritedAlignmentCanBeOverriddenAndQuotationsUseSerifNotSyntheticItalic() {
        val parsed = readBookHtml(
            """<section class="poem"><p>长风</p><p class="signature"><b>落款</b></p>
                <blockquote style="text-align:start"><em>引文</em></blockquote></section><p><i>Italic</i></p>""",
            listOf(".poem {text-align:center} .signature {text-align:right}"),
        )
        val chapter = parsed.chapters(1, 0, "书").single()
        assertEquals(parsed.spans, decodeBookSpans(chapter.formatting))
        assertTrue(decodeBookSpans("0,1,8192").isEmpty())
        val projection = ReaderTextCoordinates(parsed.text, true, parsed.spans)
        assertEquals("长风\n落款\n引文\n　　Italic", projection.formatted)
        val spans = layoutBookSpans(chapter, true, projection)
        assertEquals(TextAlign.Center, bookParagraphStyle(spans, 0, 2)?.textAlign)
        assertEquals(TextAlign.End, bookParagraphStyle(spans, 3, 2)?.textAlign)
        assertEquals(1.em, bookParagraphStyle(spans, 6, 2)?.textIndent?.restLine)
        val quote = bookSpanRanges(spans, 6, 2, Color.Black).single().item
        assertNull(quote.fontStyle)
        assertEquals(FontFamily.Serif, quote.fontFamily)
        assertEquals(.94.em, quote.fontSize)
        assertEquals(.78f, quote.color.alpha, .004f)
        assertEquals(FontStyle.Italic, bookSpanRanges(spans, 11, 6).single().item.fontStyle)
    }

    @Test fun rubyCanBeHiddenWithoutTouchingTheStoredTextOrMovingHighlights() {
        val html = """<p>前<ruby>漢字<rp>(</rp><rt>hànzì</rt><rp>)</rp></ruby><b>書風</b>🙂</p>"""
        val parsed = readBookHtml(html)
        assertEquals("前漢字（hànzì）書風🙂", parsed.text)
        assertEquals(parsed.text, readBookHtml(html.replace("漢字", "\n  漢字\n  ")
            .replace("<rt>", "\n  <rt>").replace("</rt>", "</rt>\n")).text)
        assertEquals("前漢字書風🙂", readBookHtml(html, includeRuby = false).text)
        val ruby = parsed.spans.single { it.style and BookTextStyle.Ruby != 0 }
        assertEquals("（hànzì）", parsed.text.substring(ruby.start, ruby.end))
        val chapter = parsed.chapters(3, 0, "诗").single()
        assertEquals(encodeBookSpans(parsed.spans), chapter.formatting)
        val coords = ReaderTextCoordinates(chapter.content, false, parsed.spans, showRuby = false, chineseConversion = 1)
        assertEquals("前汉字书风🙂", coords.formatted)
        val bold = layoutBookSpans(chapter, false, coords).single()
        assertEquals("书风", coords.formatted.substring(bold.start, bold.end))
        assertEquals(ruby.start, coords.raw(3, endExclusive = true))
        assertEquals(ruby.end, coords.raw(3))
        val mark = Highlight(bookId = 3, chapterIndex = 0, selectedText = "書風",
            startOffset = ruby.end, endOffset = ruby.end + 2)
        val shown = requireNotNull(mark.toReaderMark(chapter.content, coords))
        assertEquals("书风", coords.formatted.substring(shown.start, shown.end))
        assertEquals("書風", chapter.content.substring(coords.raw(shown.start), coords.raw(shown.end, true)))
        assertEquals(parsed.text, ReaderTextCoordinates(chapter.content, false, parsed.spans).formatted)
    }

    @Test fun chineseConversionPreservesImageReferencesAndAllUtf16Boundaries() {
        val suffix = "𠮷🙂[IMG:epzip:图书路径|500|300]あ"
        val plain = "皇后和头发：干净的汉字、龙书" + suffix
        val traditional = "皇后和頭髮：乾淨的漢字、龍書" + suffix
        assertSame(plain, convertReaderChinese(plain, 0))
        assertEquals(traditional, convertReaderChinese(plain, 2))
        assertEquals(plain, convertReaderChinese(traditional, 1))
        assertSame(plain, convertReaderChinese(plain, -1))
        for ((mode, tables) in listOf(
            1 to listOf(ReaderChineseTables.TSSingles, ReaderChineseTables.TSPairs),
            2 to listOf(ReaderChineseTables.STSingles, ReaderChineseTables.STPairs),
        )) {
            tables.forEachIndexed { index, table ->
                val size = index + 1
                for (row in table.chunked(size * 2)) {
                    assertEquals(row.drop(size), convertReaderChinese(row.take(size), mode))
                }
            }
        }
    }

    @Test fun importedForewordMustNotRenumberAnExplicitHorizontalOrVerticalChapterHeading() {
        for (title in listOf("第1章 临岸", "第一卷 第三十六章", "第 ０４ 話", "序章", "Chapter IV")) {
            assertEquals("", chapterEyebrow(2, title))
            val page = verticalDocument(title, 2, "书", emptyList(), emptyList(), "vertical-rl", 18f, 32f,
                Color.Black, Color.White, false)
            val doc = Jsoup.parse(page.html)
            assertTrue(doc.select("h1 small").isEmpty())
            assertEquals(title, doc.selectFirst("h1")!!.text())
        }
        assertEquals("第 02 章", chapterEyebrow(2, "临岸"))
    }

    @Test fun verticalHtmlUsesOpaqueResourcesAndRetainsOffsetsForTwoDigitRuns() {
        val typography = VerticalTypography(31, 18, 13f, .07f, 500, 4,
            "/private/fonts/untrusted.otf", false, "ja-JP")
        val text = "第12年\n第2026年\n<script>alert(1)</script>"
        val page = verticalDocument("标题", 2, text, emptyList(), emptyList(), "vertical-rl", 24f, 39f,
            Color.White, Color.Black, true, 3, 2, 1, typography)
        val doc = Jsoup.parse(page.html)
        val css = doc.select("style").first()!!.data()
        assertFalse(page.html.contains("untrusted.otf"))
        assertEquals("ja-JP", doc.selectFirst("html")!!.attr("lang"))
        assertEquals(1, doc.select("script").size)
        for (fragment in listOf("url('/font')", "/paper?", "/bleed?", "background-attachment:local",
            "padding:18px 31px", "margin-block-start:13.0px", "font-weight:465", "0.92",
            "text-combine-upright:digits 2", "'vchw' 1", "letter-spacing:0.07em", "text-align:start")) {
            assertTrue(fragment, css.contains(fragment))
        }
        assertEquals("12", doc.select("p").first()!!.select(".digits").single().text())
        assertTrue(doc.select("p")[1].select(".digits").isEmpty())
        for (part in doc.select("[data-offset]")) {
            assertTrue(text.startsWith(part.wholeText(), part.attr("data-offset").toInt()))
        }
    }

    @Test fun fontEndpointAcceptsOnlyTheActivePrivateFontOrABundledFace() {
        val context: Context = RuntimeEnvironment.getApplication()
        val face = VerticalTypography(fontFamilyIndex = 1)
        val bytes = context.resources.openRawResource(R.font.noto_serif_sc_variable).use { it.readBytes() }
        val response = requireNotNull(verticalFontResponse(context, face))
        assertEquals("font/ttf", response.mimeType)
        assertArrayEquals(bytes, response.data.use { it.readBytes() })
        val outside = File.createTempFile("outside-reader", ".ttf", context.cacheDir)
        val fonts = File(context.filesDir, "fonts").apply { mkdirs() }
        val inside = File.createTempFile("selected", ".ttf", fonts)
        try {
            outside.writeBytes(bytes)
            inside.writeBytes(bytes)
            val custom = VerticalTypography(fontFamilyIndex = 4, customFontPath = inside.absolutePath)
            assertNull(verticalFontResponse(context, custom.copy(customFontPath = outside.absolutePath)))
            assertNull(verticalFontResponse(context, custom.copy(fontFamilyIndex = 0)))
            assertArrayEquals(bytes, requireNotNull(verticalFontResponse(context, custom)).data.use { it.readBytes() })
            inside.writeBytes(ByteArray(90))
            assertNull(verticalFontResponse(context, custom))
        } finally {
            outside.delete()
            inside.delete()
        }
    }
}
