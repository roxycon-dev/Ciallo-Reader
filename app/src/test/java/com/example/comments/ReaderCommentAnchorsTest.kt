package com.example.comments

import com.example.ui.reader.ChapterCommentTab
import com.example.ui.reader.chapterCommentParagraphs
import com.example.ui.reader.defaultChapterCommentTab
import com.example.ui.reader.readerParagraphBlocks
import com.example.ui.reader.readerScrollChunkRanges
import com.example.ui.maskWeReadApiKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ReaderCommentAnchorsTest {
    @Test fun defaultTabPrefersChapterCommentsThenHighlightsThenBookReviews() {
        val reviews = ChapterCommentSummary("bangumi", "Bangumi", "book", "anchor", bookReviewCount = 3)
        val highlight = NovelCommentItem("mark", "", content = "划线", providerId = "weread")
        val highlights = reviews.copy(providerId = "weread", highlights = listOf(highlight))
        assertEquals(ChapterCommentTab.Chapter, defaultChapterCommentTab(null))
        assertEquals(ChapterCommentTab.Book, defaultChapterCommentTab(reviews))
        assertEquals(ChapterCommentTab.Highlights, defaultChapterCommentTab(highlights))
        assertEquals(ChapterCommentTab.Chapter, defaultChapterCommentTab(highlights.copy(chapterCommentCount = 1)))
    }

    @Test fun textOffsetsIncludeIndentAndCountOnlyNonblankParagraphs() {
        val chapter = "\n\n　　第一段\n\n \t\n\r\n第二段\n"
        val index = chapterCommentParagraphs(chapter)
        assertEquals(listOf("　　第一段", "第二段"), index.paragraphs)
        assertNull(index.at(0))
        assertNull(index.at(chapter.indexOf('\t')))
        assertEquals(0, index.at(chapter.indexOf("第一"))?.index)
        assertEquals(1, index.at(chapter.indexOf("第二"))?.index)
        assertNull(index.at(chapter.lastIndex))
    }

    @Test fun adjacentAndInlineImagesAreNeverAssignedTextIndices() {
        val image = "[IMG:chapter.png|160|240]"
        val chapter = "图前$image$image\n\n图后\n$image\n最后"
        val index = chapterCommentParagraphs(chapter)
        assertEquals(listOf("图前", "图后", "最后"), index.paragraphs)
        assertNull(index.at(chapter.indexOf(image)))
        assertNull(index.at(chapter.lastIndexOf(image) + image.length - 1))
        for (block in readerParagraphBlocks(chapter, 0, 500f, 800f, 2f)) {
            if (block.image == null) assertEquals(block.text, index.at(block.offset)?.text)
            else assertNull(index.at(block.offset))
        }
    }

    @Test fun paginationAndLazyRowCutsAlwaysResolveTheSameLongParagraph() {
        val first = "　　" + "跨页的长段落😀".repeat(260)
        val chapter = "$first\n\n[IMG:one.png|12|20]\n下一段\n末段"
        val index = chapterCommentParagraphs(chapter)
        for (budget in listOf(128, 431, 1280)) {
            val windows = readerScrollChunkRanges(chapter, budget).flatMap { range ->
                readerParagraphBlocks(chapter.substring(range), range.first, 500f, 800f, 2f).asSequence()
            }.toList()
            assertTrue(windows.count { it.image == null && it.offset < first.length } > 1)
            for (window in windows.filter { it.image == null && it.text.isNotBlank() }) {
                val paragraph = requireNotNull(index.at(window.offset))
                assertEquals(paragraph.index, index.at(window.offset + window.text.lastIndex)?.index)
                assertEquals(window.text, paragraph.text.substring(
                    window.offset - paragraph.offset, window.offset - paragraph.offset + window.text.length,
                ))
            }
            assertEquals(1, windows.count { it.image == null && it.offset < first.length &&
                it.offset + it.text.length == first.length })
        }
        assertEquals(listOf(0, 1, 2), index.inRange(first.length - 2, chapter.length).map { it.index }.toList())
    }

    @Test fun keyMaskNeverRevealsAShortKeyOrFullToken() {
        assertEquals("wrk-****1234", maskWeReadApiKey("wrk-secret1234"))
        assertEquals("wrk-****", maskWeReadApiKey("wrk-1234"))
        assertEquals("****", maskWeReadApiKey("wrk-"))
        assertEquals("****", maskWeReadApiKey("x"))
    }
}
