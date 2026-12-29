package com.example.data.listening

import com.example.data.SpeechSource
import com.example.data.SpokenClause
import kotlin.math.roundToInt

internal enum class TimingSource { Boundary, Heuristic }
internal data class TimedSpan(val start: Int, val end: Int, val startMs: Int, val endMs: Int)
internal const val HIGHLIGHT_LEAD_MS = 70

internal class ClauseTimeline(val spans: List<TimedSpan>, val source: TimingSource, val durationMs: Int) {
    fun at(positionMs: Int, leadMs: Int = HIGHLIGHT_LEAD_MS): TimedSpan? {
        val position = (positionMs.toLong() + leadMs).coerceIn(0, durationMs.toLong())
        return spans.lastOrNull { it.startMs <= position } ?: spans.firstOrNull()
    }

    fun startMsOf(offset: Int): Int =
        spans.firstOrNull { it.end > offset }?.startMs ?: spans.lastOrNull()?.startMs ?: 0

    fun sentenceAt(positionMs: Int, sentences: List<IntRange>): IntRange? =
        at(positionMs)?.let { span -> sentences.firstOrNull { span.start in it } }

    fun nextBoundaryAfter(positionMs: Int): Int? = spans.firstOrNull { it.startMs > positionMs }?.startMs

    companion object {
        fun fromEdge(
            segment: SpeechSegment, text: String, clauses: List<SpokenClause>,
            boundaries: List<EdgeBoundary>, durationMs: Int,
        ): ClauseTimeline {
            val offsets = edgeTextOffsets(text, segment.start, segment.end)
            val sent = edgeText(text.substring(segment.start, segment.end))
            val matches = mutableListOf<Pair<Int, Int>>()
            var cursor = 0
            var misses = 0
            for (boundary in boundaries) {
                val word = boundary.text.replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&apos;", "'").replace("&quot;", "\"").replace("&amp;", "&")
                val index = sent.indexOf(word, cursor, ignoreCase = true)
                val window = if (misses >= 3) 160 else 48
                if (word.isEmpty() || index !in cursor..(cursor + window)) {
                    misses++
                    continue
                }
                misses = 0
                offsets.getOrNull(index)?.let { matches += it to boundary.offsetMs }
                cursor = index + word.length
            }
            return fromMatches(text, clauses, matches, durationMs, SpeechSource.Edge)
        }

        fun fromSystemRanges(
            segment: SpeechSegment, text: String, clauses: List<SpokenClause>,
            ranges: List<Pair<Int, Int>>, sampleRate: Int, durationMs: Int,
        ): ClauseTimeline {
            val matches = if (sampleRate <= 0 || ranges.size < 2) emptyList() else ranges.map { (start, frame) ->
                (start + segment.start) to (frame * 1000L / sampleRate).coerceIn(0, durationMs.toLong()).toInt()
            }
            return fromMatches(text, clauses, matches, durationMs, SpeechSource.System)
        }

        private fun fromMatches(
            text: String, clauses: List<SpokenClause>, matches: List<Pair<Int, Int>>,
            duration: Int, source: SpeechSource,
        ): ClauseTimeline {
            val starts = clauses.map { clause -> matches.firstOrNull { it.first in clause.start until clause.end }?.second }
            val found = starts.count { it != null }
            if (found == 0 || found * 5 < clauses.size * 3) return fromHeuristic(text, clauses, duration, source)
            val times = starts.mapIndexed { index, known ->
                known ?: run {
                    val before = (index - 1 downTo 0).firstOrNull { starts[it] != null }
                    val after = (index + 1 until starts.size).firstOrNull { starts[it] != null }
                    val low = before?.let { starts[it] } ?: 0
                    val high = after?.let { starts[it] } ?: duration
                    val fraction = (index - (before ?: -1)).toDouble() / ((after ?: starts.size) - (before ?: -1))
                    (low + (high - low) * fraction).roundToInt()
                }
            }
            return build(clauses, times, duration, TimingSource.Boundary)
        }

        fun fromHeuristic(
            text: String, clauses: List<SpokenClause>, durationMs: Int, source: SpeechSource,
        ): ClauseTimeline {
            val (lead, tail) = when (source) {
                SpeechSource.System -> 0 to 120
                SpeechSource.Edge -> 90 to 220
                SpeechSource.Custom -> 150 to 250
            }
            return weighted(clauses, durationMs, lead, tail, clauses.map { weight(text, it) })
        }

        fun fromLegacyWeights(clauses: List<SpokenClause>, durationMs: Int): ClauseTimeline =
            weighted(clauses, durationMs, 0, 0, clauses.map { it.weight.toDouble() })

        private fun weighted(
            clauses: List<SpokenClause>, duration: Int, lead: Int, tail: Int, weights: List<Double>,
        ): ClauseTimeline {
            val first = lead.coerceAtMost(duration.coerceAtLeast(0) / 3)
            val available = (duration - first - tail.coerceAtMost(duration.coerceAtLeast(0) / 3)).coerceAtLeast(0)
            val total = weights.sum().coerceAtLeast(1.0)
            var weight = 0.0
            val starts = weights.map { unit ->
                (first + available * weight / total).roundToInt().also { weight += unit }
            }
            return build(clauses, starts, duration, TimingSource.Heuristic)
        }

        private fun build(
            clauses: List<SpokenClause>, starts: List<Int>, duration: Int, source: TimingSource,
        ): ClauseTimeline {
            val length = duration.coerceAtLeast(0)
            var previous = 0
            val times = starts.map { it.coerceIn(previous, length).also { time -> previous = time } }
            val spans = clauses.mapIndexed { index, clause ->
                TimedSpan(clause.start, clause.end, times[index], times.getOrElse(index + 1) { length })
            }
            return ClauseTimeline(spans, source, length)
        }

        private fun weight(text: String, clause: SpokenClause): Double {
            var offset = clause.start
            var total = 0.0
            var latinWord = false
            while (offset < clause.end) {
                val code = text.codePointAt(offset)
                val latin = Character.UnicodeScript.of(code) == Character.UnicodeScript.LATIN && Character.isLetter(code)
                val punctuationLength = when {
                    text.startsWith("...", offset) -> 3
                    text.startsWith("……", offset) || text.startsWith("——", offset) -> 2
                    else -> 0
                }
                total += when {
                    punctuationLength > 0 -> if (code == '—'.code) 2.0 else 4.0
                    latin -> if (latinWord) .30 else .80
                    Character.isDigit(code) -> .55
                    Character.isLetter(code) -> 1.0
                    code.toChar() in "。！？.!?；;" -> 3.2
                    code.toChar() in "，,、：:" -> 1.6
                    else -> 0.0
                }
                latinWord = latin
                offset += if (punctuationLength > 0) punctuationLength else Character.charCount(code)
            }
            return total.coerceAtLeast(.1)
        }
    }
}
