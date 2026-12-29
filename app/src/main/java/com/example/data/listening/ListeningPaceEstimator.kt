package com.example.data.listening

import com.example.data.ListeningChapter
import com.example.data.SentencePosition
import kotlin.math.roundToLong

internal class ListeningPaceEstimator {
    private var observed: Double? = null
    private var speed = 1f
    private var chapter: ListeningChapter? = null
    private var prefixes = longArrayOf(0)
    private var chapterRate = 230.0
    val msPerChar: Double get() = (observed ?: 230.0) / speed
    val durationMs: Long get() = (prefixes.last() * chapterRate).roundToLong()

    fun bind(chapter: ListeningChapter, speed: Float) {
        if (this.chapter === chapter && this.speed == speed) return
        this.chapter = chapter
        this.speed = speed
        prefixes = LongArray(chapter.paragraphs.size + 1)
        chapter.paragraphs.forEachIndexed { index, paragraph ->
            prefixes[index + 1] = prefixes[index] + countSpeakable(paragraph.text)
        }
        chapterRate = msPerChar
    }

    fun finish(chars: Int, duration: Int) {
        if (chars <= 0 || duration <= 0) return
        val measurement = duration.toDouble() * speed / chars
        observed = (observed ?: 230.0) * .75 + measurement * .25
    }

    private fun before(paragraph: Int, offset: Int): Long {
        val text = chapter?.paragraphs?.getOrNull(paragraph)?.text ?: return 0
        return prefixes[paragraph] + countSpeakable(text, end = offset.coerceIn(0, text.length))
    }

    fun positionMs(paragraph: Int, offset: Int, intraSegmentMs: Int = 0): Long =
        ((before(paragraph, offset) * chapterRate).roundToLong() + intraSegmentMs).coerceIn(0, durationMs)

    fun progress(paragraph: Int, offset: Int): Float =
        (before(paragraph, offset).toDouble() / prefixes.last().coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)

    fun target(ms: Long): SentencePosition? {
        val paragraphs = chapter?.paragraphs?.takeIf { it.isNotEmpty() } ?: return null
        val chars = (ms.coerceIn(0, durationMs) / chapterRate).roundToLong()
        val index = paragraphs.indices.lastOrNull { prefixes[it] <= chars } ?: 0
        val text = paragraphs[index].text
        var offset = 0
        var remaining = chars - prefixes[index]
        while (offset < text.length && remaining > 0) {
            val code = text.codePointAt(offset)
            if (Character.isLetterOrDigit(code)) remaining--
            offset += Character.charCount(code)
        }
        return SentencePosition(index, offset)
    }
}
