package com.example.comments

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.example.ui.reader.CommentSheetTarget
import com.example.ui.reader.ChapterCommentTab
import com.example.ui.reader.ReaderCommentBadgeHits
import com.example.ui.reader.chapterCommentParagraphs
import com.example.ui.reader.defaultChapterCommentTab
import com.example.ui.reader.readerParagraphBlocks
import com.example.ui.reader.readerScrollChunkRanges
import com.example.ui.reader.placeCommentBadge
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

    @Test fun hitRegistryRejectsPreviewAndStaleGenerationsAndUnregistersBothLeaves() {
        val hits = ReaderCommentBadgeHits()
        val current = Any()
        val next = Any()
        val preview = ReaderCommentBadgeHits.Target(1, CommentSheetTarget.Paragraph(0, "预览"))
        val first = ReaderCommentBadgeHits.Target(0, CommentSheetTarget.Paragraph(4, "左页"))
        val second = ReaderCommentBadgeHits.Target(0, CommentSheetTarget.Paragraph(5, "右页"))
        val left = Rect(10f, 20f, 34f, 34f)
        val right = left.translate(Offset(300f, 0f))
        hits.activate(current)
        hits.register("left", current, left, first, interactive = true)
        hits.register("right", current, right, second, interactive = true)
        hits.register("preview", current, left, preview, interactive = false)
        hits.register("future", next, right, preview, interactive = true)
        assertEquals(first, hits.hit(left.center))
        assertEquals(second, hits.hit(right.center))
        assertNull(hits.hit(Offset.Zero))
        hits.unregister("left")
        assertNull(hits.hit(left.center))
        hits.activate(next)
        hits.register("stale", current, right, second, interactive = true)
        assertNull(hits.hit(right.center))
        hits.register("visible", next, left, preview, interactive = true)
        hits.deactivate(current)
        assertEquals(preview, hits.hit(left.center))
        hits.deactivate(next)
        assertNull(hits.hit(left.center))
    }

    @Test fun keyMaskNeverRevealsAShortKeyOrFullToken() {
        assertEquals("wrk-****1234", maskWeReadApiKey("wrk-secret1234"))
        assertEquals("wrk-****", maskWeReadApiKey("wrk-1234"))
        assertEquals("****", maskWeReadApiKey("wrk-"))
        assertEquals("****", maskWeReadApiKey("x"))
    }

    @Test fun badgeUsesFreeLineSpaceOrGutterWithoutCoveringText() {
        val inline = requireNotNull(placeCommentBadge(10f, 30f, 90f, 16f, 2f, 23f, 6f, false))
        assertEquals(32f, inline.x, 0f)
        assertFalse(inline.compact)
        val tight = requireNotNull(placeCommentBadge(0f, 90f, 90f, 16f, 2f, 23f, 6f, false))
        assertEquals(92f, tight.x, 0f)
        assertEquals(106f, tight.x + tight.width, 0f)
        assertTrue(tight.compact)
        val rtl = requireNotNull(placeCommentBadge(0f, 90f, 90f, 16f, 2f, 23f, 6f, true))
        assertEquals(-2f, rtl.x + rtl.width, 0f)
        assertNull(placeCommentBadge(0f, 90f, 90f, 4f, 2f, 23f, 6f, false))
    }
}
