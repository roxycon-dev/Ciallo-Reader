package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class InSegmentSeekTest {
    @Test fun seeksOnlyToSentenceStartsInTheCurrentSegmentAndParagraph() {
        val segment = SpeechSegment(2, 10, 30, listOf(10 until 20, 20 until 30))
        val clock = ClauseTimeline(listOf(TimedSpan(10, 20, 0, 450), TimedSpan(20, 30, 450, 900)),
            TimingSource.Boundary, 900)
        assertEquals(450, inSegmentSeek(segment, clock, 2, 20))
        assertEquals(0, inSegmentSeek(segment, clock, 2, 10))
        assertNull(inSegmentSeek(segment, clock, 3, 20))
        assertNull(inSegmentSeek(segment, clock, 2, 30))
        assertNull(inSegmentSeek(segment, null, 2, 20))
        assertNull(inSegmentSeek(null, clock, 2, 20))
    }
}
