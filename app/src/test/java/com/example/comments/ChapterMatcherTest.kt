package com.example.comments

import org.junit.Assert.*
import org.junit.Test

class ChapterMatcherTest {
    @Test fun matchesChineseNumeralAndCorrectsOffset() {
        val chapters = listOf(CommentRemoteChapter("8", "第八章 再会", 0), CommentRemoteChapter("9", "第九章 山雨", 1))
        assertEquals("9", CommentMatcher.alignChapter(0, "第8章 再会", chapters, 1, rejectMismatch = true)?.chapterId)
        assertNull(CommentMatcher.alignChapter(0, "第十二章 无关标题", chapters, rejectMismatch = true))
    }
}
