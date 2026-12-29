package com.example.data.listening

import com.example.data.spokenSentenceEnd
import com.example.data.spokenSentenceRange

internal data class SpeechSegment(val paragraph: Int, val start: Int, val end: Int, val sentences: List<IntRange>)

internal fun planSegment(
    text: String, paragraph: Int, start: Int, targetChars: Int, hardLimit: Int, cold: Boolean,
): SpeechSegment {
    var from = start.coerceIn(0, text.length)
    if (from in 1 until text.length && text[from].isLowSurrogate() && text[from - 1].isHighSurrogate()) from--
    while (from < text.length && (text[from] == '\r' || text[from] == '\n')) from++
    val paragraphEnd = text.indexOfAny(charArrayOf('\r', '\n'), from).let { if (it < 0) text.length else it }
    val limit = (from.toLong() + hardLimit.coerceAtLeast(2)).coerceAtMost(paragraphEnd.toLong()).toInt()
    val body = if (paragraphEnd == text.length) text else text.substring(0, paragraphEnd)
    val sentences = mutableListOf<IntRange>()
    var cursor = from
    var speakable = 0
    while (cursor < limit) {
        var end = spokenSentenceEnd(body, cursor, hardLimit).coerceIn(cursor + 1, limit)
        if (end < body.length && body[end].isLowSurrogate() && body[end - 1].isHighSurrogate()) end--
        if (end <= cursor) break
        if (sentences.isNotEmpty() && (if (cold) speakable >= 12 else end - from > targetChars)) break
        sentences += cursor until end
        speakable += countSpeakable(text, cursor, end)
        cursor = end
    }
    return SpeechSegment(paragraph, from, cursor, sentences)
}

internal fun countSpeakable(text: String, start: Int = 0, end: Int = text.length): Int {
    var offset = start
    var count = 0
    while (offset < end) {
        val code = text.codePointAt(offset)
        if (Character.isLetterOrDigit(code)) count++
        offset += Character.charCount(code)
    }
    return count
}

internal data class RestartTarget(val sentence: Int, val clause: Int)

internal fun restartTarget(text: String, clause: Int, limit: Int): RestartTarget {
    val sentence = spokenSentenceRange(text, clause, limit).first
    return RestartTarget(sentence, clause.coerceIn(sentence, text.length))
}

internal fun inSegmentSeek(
    segment: SpeechSegment?, timeline: ClauseTimeline?, paragraph: Int, sentence: Int,
): Int? = timeline?.takeIf {
    segment != null && segment.paragraph == paragraph && segment.sentences.any { it.first == sentence }
}?.startMsOf(sentence)
