package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import com.example.data.SpeechSource
import com.example.data.spokenClauses

class ClauseTimelineTest {
    private val text = "第一段话说完了，第二段里有 &amp; < 符号，第三段收尾。"
    private val segment = SpeechSegment(0, 0, text.length, listOf(text.indices))
    private val clauses = spokenClauses(text, 0, text.length)

    private fun verify(timeline: ClauseTimeline) {
        assertTrue(timeline.spans.first().startMs >= 0)
        assertEquals(segment.start, timeline.spans.first().start)
        assertEquals(segment.end, timeline.spans.last().end)
        assertEquals(1500, timeline.spans.last().endMs)
        timeline.spans.zipWithNext().forEach { (first, second) ->
            assertEquals(first.end, second.start)
            assertEquals(first.endMs, second.startMs)
            assertTrue(first.startMs <= second.startMs)
        }
        val offsets = (0..1500).map { timeline.at(it)!!.start }
        assertEquals(offsets.sorted(), offsets)
    }

    @Test fun allBuildersPreserveCoverageAndBoundaryOrder() {
        val edge = listOf(EdgeBoundary(900_000, 0, "第一段"), EdgeBoundary(1_000_000, 0, "missing"),
            EdgeBoundary(6_000_000, 0, "第二段"), EdgeBoundary(7_000_000, 0, "&amp;"),
            EdgeBoundary(7_200_000, 0, "&lt;"), EdgeBoundary(11_000_000, 0, "第三段"))
        val online = ClauseTimeline.fromEdge(segment, text, clauses, edge, 1500)
        assertEquals(TimingSource.Boundary, online.source)
        assertEquals(600, online.spans[1].startMs)
        assertEquals(online.spans[0], online.at(529))
        assertEquals(online.spans[1], online.at(530))
        assertEquals(600, online.nextBoundaryAfter(500))
        assertEquals(segment.sentences.first(), online.sentenceAt(600, segment.sentences))
        assertEquals(720, online.startMsOf(clauses.last().start))
        verify(online)

        val ranges = clauses.mapIndexed { i, clause -> clause.start to i * 5000 }
        val system = ClauseTimeline.fromSystemRanges(segment, text, clauses, ranges, 10_000, 1500)
        assertEquals(TimingSource.Boundary, system.source)
        assertEquals(500, system.spans[1].startMs)
        verify(system)
        for (source in SpeechSource.entries) verify(ClauseTimeline.fromHeuristic(text, clauses, 1500, source))
    }

    @Test fun entityDecodingAndWiderSearchRecoverAfterRepeatedBoundaryMisses() {
        val line = "Opening, " + "x".repeat(70) + ", can't, \"close\"."
        val clip = SpeechSegment(0, 0, line.length, listOf(line.indices))
        val parts = spokenClauses(line, 0, line.length)
        val words = listOf("Opening", "miss one", "miss two", "miss three", "can&apos;t", "&quot;close&quot;")
            .mapIndexed { index, word -> EdgeBoundary(index * 1_000_000L, 0, word) }
        val timeline = ClauseTimeline.fromEdge(clip, line, parts, words, 1500)
        assertEquals(TimingSource.Boundary, timeline.source)
        assertEquals(500, timeline.at(510, 0)?.startMs)
        assertTrue(timeline.spans.any { it.startMs == 400 })
    }

    @Test fun sparseRangesUseTheHeuristic() {
        val edge = listOf(EdgeBoundary(900_000, 0, "第一段"))
        assertEquals(TimingSource.Heuristic, ClauseTimeline.fromEdge(segment, text, clauses, edge, 1500).source)
        assertEquals(TimingSource.Heuristic, ClauseTimeline.fromSystemRanges(
            segment, text, clauses, listOf(0 to 0), 24_000, 1500).source)
    }
}
