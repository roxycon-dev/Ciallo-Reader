package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import com.example.data.SpeechSource
import com.example.data.spokenClauses

class RestartMappingTest {
    @Test fun doublingSpeedRestartsAtTheOldClauseRatherThanTheOldTime() {
        val text = "我们已经走到河边，远处云层缓缓飘动，岸边的人都抬头望着。"
        val clauses = spokenClauses(text, 0, text.length)
        val original = ClauseTimeline.fromHeuristic(text, clauses, 2600, SpeechSource.System)
        val faster = ClauseTimeline.fromHeuristic(text, clauses, 1300, SpeechSource.System)
        val elapsed = original.spans[1].startMs + 4
        val heard = original.at(elapsed, 0)!!
        val restart = restartTarget(text, heard.start, 480)
        val landing = faster.at(faster.startMsOf(restart.clause), 0)!!
        assertEquals(heard.start, landing.start)
        assertTrue(faster.at(elapsed, 0)!!.start > landing.start)
        assertTrue(restart.sentence <= restart.clause)
        for (clause in clauses) {
            val target = restartTarget(text, clause.start, 480)
            assertTrue(faster.at(faster.startMsOf(target.clause), 0)!!.start <= clause.start)
        }
    }
}
