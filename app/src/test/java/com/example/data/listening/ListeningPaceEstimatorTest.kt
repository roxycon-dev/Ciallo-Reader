package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import com.example.data.ListeningChapter
import com.example.data.spokenParagraphs

class ListeningPaceEstimatorTest {
    @Test fun emaConvergesWithoutChangingThePublishedChapterDuration() {
        val chapters = spokenParagraphs("第一句在读。第二句也在读。\n这里开始下一段。")
        val chapter = ListeningChapter("book", "one", "Book", "One", chapters)
        val pace = ListeningPaceEstimator()
        pace.bind(chapter, 1f)
        val duration = pace.durationMs
        assertEquals(230.0, pace.msPerChar, .001)
        pace.finish(10, 1000)
        assertEquals(197.5, pace.msPerChar, .001)
        repeat(25) { pace.finish(10, 1000) }
        assertEquals(100.0, pace.msPerChar, .1)
        assertEquals(duration, pace.durationMs)
        for (paragraph in chapters.indices) {
            val position = pace.positionMs(paragraph, 3)
            val target = pace.target(position)!!
            assertEquals(paragraph, target.paragraph)
            assertTrue(kotlin.math.abs(target.offset - 3) <= 1)
        }
        pace.bind(chapter, 2f)
        assertTrue(pace.durationMs < duration / 2)
        assertEquals(50.0, pace.msPerChar, .1)
    }
}
